#!/usr/bin/env bash
# M0.3 spike: checks the Ollama runtime that DecisionDesk uses for chat (qwen3:8b) and
# embeddings (nomic-embed-text). Run it in the runner container; see README.md.
# It ends with a SUMMARY block to paste back. Raw responses go to out/ollama/.
set -uo pipefail
cd "$(dirname "$0")" || exit 1
# shellcheck source=lib.sh
. ./lib.sh

OLLAMA_URL="${OLLAMA_URL:-http://ollama:11434}"
CHAT_MODEL="${CHAT_MODEL:-qwen3:8b}"
EMBED_MODEL="${EMBED_MODEL:-nomic-embed-text}"
D="$OUT_DIR/ollama"
mkdir -p "$D"

result config.chat_model "$CHAT_MODEL"
result config.embed_model "$EMBED_MODEL"

# ---------------------------------------------------------------------------
section "1. Is Ollama up?"
if ! wait_for "$OLLAMA_URL/api/version" 300; then
  result ollama.reachable "no answer at $OLLAMA_URL after 300s"
  finish ollama
  exit 1
fi
get_to "$OLLAMA_URL/api/version" "$D/version.json" >/dev/null
result ollama.version "$(jq -r '.version // "unknown"' "$D/version.json" 2>/dev/null)"

# ---------------------------------------------------------------------------
section "2. Pull the models (the first run downloads about 5.5 GB)"
for model in "$EMBED_MODEL" "$CHAT_MODEL"; do
  log "pulling $model ..."
  f="$D/pull-$(safe "$model").json"
  read -r code secs < <(post_json "$OLLAMA_URL/api/pull" "$(jq -nc --arg m "$model" '{model: $m, stream: false}')" "$f" 7200)
  result "pull.$model" "HTTP $code in ${secs}s: $(jq -r '.status // .error // "no status"' "$f" 2>/dev/null)"
done

# ---------------------------------------------------------------------------
section "3. Embeddings: size and a relevance sanity check"
# nomic-embed-text expects task prefixes: search_document for stored chunks, search_query for questions.
DOC_RULE="search_document: Merit scholarships are open to students in year 2 or above with a cumulative GPA of at least 3.5."
DOC_OTHER="search_document: The cafeteria opens at 8 am on weekdays and serves vegetarian meals."
QUERY="search_query: Can a second-year student with a 3.6 GPA get the merit scholarship?"
body=$(jq -nc --arg m "$EMBED_MODEL" --arg a "$DOC_RULE" --arg b "$DOC_OTHER" --arg q "$QUERY" \
  '{model: $m, input: [$a, $b, $q]}')
read -r code secs < <(post_json "$OLLAMA_URL/api/embed" "$body" "$D/embed.json" 300)
if [ "$code" = "200" ]; then
  result embed.http "200 in ${secs}s (3 inputs, includes model load on the first run)"
  result embed.vectors "$(jq '.embeddings | length' "$D/embed.json")"
  result embed.dims "$(jq '.embeddings[0] | length' "$D/embed.json") (docs expect 768)"
  result embed.norm_first "$(jq -r "$JQ_COSINE"' dot(.embeddings[0]; .embeddings[0]) | sqrt | r3' "$D/embed.json") (1.0 means already normalised)"
  result embed.cos_query_vs_rule "$(jq -r "$JQ_COSINE"' cos(.embeddings[2]; .embeddings[0]) | r3' "$D/embed.json")"
  result embed.cos_query_vs_cafeteria "$(jq -r "$JQ_COSINE"' cos(.embeddings[2]; .embeddings[1]) | r3' "$D/embed.json")"
else
  result embed.http "HTTP $code in ${secs}s: $(one_line "$D/embed.json" 300)"
fi

# ---------------------------------------------------------------------------
section "4. Chat: question plan as JSON (thinking off, temperature 0, num_ctx 8192)"
# The same shape as QuestionPlan in docs/05-ai-decision-pipeline.md, kept loose where the Java
# record will be loose (facts, options and combine are free-form objects here).
PLAN_SCHEMA='{
  "type": "object",
  "properties": {
    "questionType": {"type": "string", "enum": ["DIRECT_INFO", "PROCEDURAL", "COMPARISON", "POLICY",
                     "MULTI_CONDITION_DECISION", "SUPPORT_STRENGTH", "OUT_OF_SCOPE"]},
    "searchQueries": {"type": "array", "items": {"type": "string"}},
    "facts": {"type": "object"},
    "decisions": {"type": "array", "items": {
      "type": "object",
      "properties": {
        "key": {"type": "string"},
        "type": {"type": "string", "enum": ["BOOLEAN", "CHOICE", "SCORE", "CLASSIFICATION"]},
        "instructions": {"type": "string"},
        "query": {"type": "integer"},
        "facts": {"type": "array", "items": {"type": "string"}},
        "options": {"type": "object"}
      },
      "required": ["key", "type", "instructions", "query", "facts"]
    }},
    "combine": {"type": "object"}
  },
  "required": ["questionType", "searchQueries", "facts", "decisions", "combine"]
}'

SYSTEM_PROMPT='You turn a user question about an organisation'"'"'s policies into a JSON plan. Rules:
- questionType: one of DIRECT_INFO, PROCEDURAL, COMPARISON, POLICY, MULTI_CONDITION_DECISION, SUPPORT_STRENGTH, OUT_OF_SCOPE.
- searchQueries: short search phrases, one per policy rule that must be looked up.
- facts: only values the user states in the question, with camelCase keys.
- decisions: one atomic condition each; never join two conditions with "and". Each has key (snake_case),
  type (BOOLEAN for yes/no; CHOICE with 2-10 options as a map of UPPER_CASE key to a short description),
  instructions (one question about the policy), query (index into searchQueries) and facts (keys it needs).
- combine: an expression over decision keys, e.g. {"op": "ALL_OF", "args": ["a", "b", {"op": "NOT_EQUALS", "key": "c", "value": "X"}]}.
Reply with the JSON object only.'

QUESTION="I'm a 2nd-year student with a 3.6 GPA and I already have a sports scholarship. Am I eligible for the merit scholarship?"

chat_body=$(jq -nc --arg m "$CHAT_MODEL" --arg s "$SYSTEM_PROMPT" --arg q "$QUESTION" --argjson f "$PLAN_SCHEMA" '{
  model: $m,
  stream: false,
  think: false,
  format: $f,
  options: {temperature: 0, num_ctx: 8192},
  messages: [{role: "system", content: $s}, {role: "user", content: $q}]
}')

for run in cold warm; do
  f="$D/chat-$run.json"
  log "$run run ..."
  read -r code secs < <(post_json "$OLLAMA_URL/api/chat" "$chat_body" "$f" 900)
  if [ "$code" != "200" ]; then
    result "chat.$run.http" "HTTP $code in ${secs}s: $(one_line "$f" 400)"
    continue
  fi
  result "chat.$run.http" "200 in ${secs}s"
  result "chat.$run.speed" "$(jq -r '
    def s(ns): (ns // 0) / 1e9 | . * 100 | round / 100;
    "\(.eval_count // 0) tokens out at \(if (.eval_duration // 0) > 0 then (.eval_count / (.eval_duration / 1e9) | . * 10 | round / 10) else "?" end) tok/s; prompt \(.prompt_eval_count // 0) tokens in \(s(.prompt_eval_duration))s; load \(s(.load_duration))s; total \(s(.total_duration))s"' "$f")"
  content="$D/plan-$run.json"
  jq -r '.message.content // ""' "$f" > "$content"
  if jq -e 'type == "object"' "$content" >/dev/null 2>&1; then
    result "chat.$run.valid_json" "yes"
    result "chat.$run.missing_keys" "$(jq -r '. as $p | ["questionType", "searchQueries", "facts", "decisions", "combine"] | map(select(. as $k | $p | has($k) | not)) | if length == 0 then "none" else join(",") end' "$content")"
    result "chat.$run.question_type" "$(jq -r '.questionType // "?"' "$content")"
    result "chat.$run.facts" "$(jq -c '.facts // {}' "$content")"
    result "chat.$run.decisions" "$(jq -r '.decisions // [] | "\(length): " + (map("\(.key // "?")[\(.type // "?")]") | join(", "))' "$content")"
  else
    result "chat.$run.valid_json" "NO: $(one_line "$content" 300)"
  fi
  result "chat.$run.think_text" "$(jq -r '((.message.content // "") | test("<think>")) or (((.message.thinking // "") | length) > 0) | if . then "PRESENT (must be stripped)" else "none" end' "$f")"
done
if [ -s "$D/plan-warm.json" ]; then
  result chat.warm.plan "$(jq -c . "$D/plan-warm.json" 2>/dev/null || one_line "$D/plan-warm.json" 1500)"
fi

# ---------------------------------------------------------------------------
section "5. Where the loaded models live (GPU or CPU memory)"
get_to "$OLLAMA_URL/api/ps" "$D/ps.json" >/dev/null
while IFS= read -r line; do
  result "loaded.${line%%=*}" "${line#*=}"
done < <(jq -r '.models // [] | .[] |
  "\(.name)=\(if (.size // 0) > 0 then ((.size_vram // 0) * 100 / .size | floor) else 0 end)% in GPU memory, \((.size // 0) / 1e9 * 10 | floor / 10) GB, context \(.context_length // "?")"' "$D/ps.json" 2>/dev/null)

finish ollama
