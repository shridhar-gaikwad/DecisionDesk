#!/usr/bin/env bash
# M0.3 spike: finds out what the Laya System 1 server (laya-serve) accepts on POST /v1/systemone,
# for the decision types DecisionDesk needs (choice, noul, score), and how fast it answers.
# Run it in the runner container; see README.md. It ends with a SUMMARY block to paste back.
# Raw requests and responses go to out/laya/.
set -uo pipefail
cd "$(dirname "$0")" || exit 1
# shellcheck source=lib.sh
. ./lib.sh

LAYA_URL="${LAYA_URL:-http://laya:8000}"
SYSTEM1_MODEL="${SYSTEM1_MODEL:-}"
D="$OUT_DIR/laya"
mkdir -p "$D"

result config.laya_url "$LAYA_URL"
result config.system1_model "${SYSTEM1_MODEL:-(not set: server default)}"

# ---------------------------------------------------------------------------
section "1. Is laya-serve up? (the first start installs and loads the model; allow up to 20 minutes)"
if ! wait_for "$LAYA_URL/" 1200; then
  result laya.reachable "no answer at $LAYA_URL after 1200s; paste: docker compose -f compose.yml logs --tail 80 laya"
  finish laya
  exit 1
fi
result laya.reachable "yes"

# ---------------------------------------------------------------------------
section "2. Which paths answer a GET?"
for path in / /health /healthz /v1/health /ready /docs /openapi.json /v1/models /v1/systemone; do
  f="$D/get$(safe "$path").txt"
  read -r code secs < <(get_to "$LAYA_URL$path" "$f" 60)
  result "get.$path" "HTTP $code in ${secs}s: $(one_line "$f" 160)"
done

# ---------------------------------------------------------------------------
section "3. The request schema, if the server publishes OpenAPI"
JQ_OPENAPI='
def t: if type == "object" then (.type // .["$ref"] // ((.anyOf // .oneOf // .allOf // []) | map(t) | join("|")))
       elif type == "array" then map(t) | join("|")
       else tostring end;
def en: if (type == "object") and has("enum") then " enum=" + (.enum | map(tostring) | join("|")) else "" end;
(.paths // {} | to_entries[] | "path \(.key): \(.value | keys | join(","))"),
(.components.schemas // {} | to_entries[] |
  "schema \(.key) required=[\((.value.required // []) | join(","))]\(.value | en)",
  ((.value.properties // {}) | to_entries[] |
    "  .\(.key): \(.value | t)\(.value | en)\(if (.value | type) == "object" and (.value | has("default")) then " default=\(.value.default | tojson)" else "" end)\(if (.value.additionalProperties? | type) == "object" then " map-of=\(.value.additionalProperties | t)" else "" end)"))
'
if [ -s "$D/get_openapi.json.txt" ] && jq -e '.paths' "$D/get_openapi.json.txt" >/dev/null 2>&1; then
  cp "$D/get_openapi.json.txt" "$D/openapi.json"
  n=0
  while IFS= read -r line; do
    n=$((n + 1))
    result "openapi.$(printf '%03d' "$n")" "$line"
  done < <(jq -r "$JQ_OPENAPI" "$D/openapi.json" 2>&1 | head -n 120)
else
  result openapi "not published (the probes below are the only source)"
fi

# ---------------------------------------------------------------------------
section "4. Probe POST /v1/systemone with candidate request shapes"
# The documented shape (docs/05-ai-decision-pipeline.md) is choice_options_map; the others are
# variants, so error messages show which field names the server really uses.
POLICY="Merit scholarships are open to students in year 2 or above with a cumulative GPA of at least 3.5."
STATE=$(jq -nc --arg p "$POLICY" '{policy: $p, applicant: {yearOfStudy: 2, gpa: 3.6}}')
STATE_LOW_GPA=$(jq -nc --arg p "$POLICY" '{policy: $p, applicant: {yearOfStudy: 2, gpa: 3.2}}')
STATE_QUESTION=$(jq -nc '{question: "I am a 2nd-year student with a 3.6 GPA. Am I eligible for the merit scholarship?"}')
GPA_Q="Does the applicant's GPA meet the policy's minimum GPA?"
YEAR_Q="Does the applicant's year of study meet the policy's minimum year?"
SCORE_Q="How strongly does the policy support awarding the merit scholarship to this applicant?"

# request STATE QUESTIONS: the full body; "model" only when SYSTEM1_MODEL is set.
request() {
  jq -nc --argjson s "$1" --argjson q "$2" --arg m "$SYSTEM1_MODEL" \
    '(if $m == "" then {} else {model: $m} end) + {state: $s, questions: $q}'
}

OK_BODY=""
OK_NAME=""
# try_request NAME STATE QUESTIONS: send one probe and record the answer.
try_request() {
  local name="$1" body code secs
  body=$(request "$2" "$3")
  printf '%s\n' "$body" > "$D/req-$name.json"
  read -r code secs < <(post_json "$LAYA_URL/v1/systemone" "$body" "$D/resp-$name.json" 600)
  result "probe.$name" "HTTP $code in ${secs}s"
  result "probe.$name.body" "$(one_line "$D/resp-$name.json" 700)"
  if [ "$code" = "200" ] && [ -z "$OK_BODY" ]; then
    OK_BODY="$body"
    OK_NAME="$name"
  fi
}

try_request choice_options_map "$STATE" "$(jq -nc --arg i "$GPA_Q" \
  '{gpa_ok: {type: "choice", instructions: $i, options: {YES: "meets the minimum", NO: "does not meet the minimum"}}}')"
try_request choice_options_list "$STATE" "$(jq -nc --arg i "$GPA_Q" \
  '{gpa_ok: {type: "choice", instructions: $i, options: ["YES", "NO"]}}')"
try_request choice_choices_map "$STATE" "$(jq -nc --arg i "$GPA_Q" \
  '{gpa_ok: {type: "choice", instructions: $i, choices: {YES: "meets the minimum", NO: "does not meet the minimum"}}}')"
try_request choice_low_gpa "$STATE_LOW_GPA" "$(jq -nc --arg i "$GPA_Q" \
  '{gpa_ok: {type: "choice", instructions: $i, options: {YES: "meets the minimum", NO: "does not meet the minimum"}}}')"
try_request noul "$STATE" "$(jq -nc --arg i "$GPA_Q" \
  '{gpa_ok: {type: "noul", instructions: $i}}')"
try_request score_levels_list "$STATE" "$(jq -nc --arg i "$SCORE_Q" \
  '{support: {type: "score", instructions: $i, levels: ["NONE", "WEAK", "MODERATE", "STRONG"]}}')"
try_request score_levels_map "$STATE" "$(jq -nc --arg i "$SCORE_Q" \
  '{support: {type: "score", instructions: $i, levels: {"1": "no support", "2": "weak support", "3": "moderate support", "4": "strong support"}}}')"
try_request score_bare "$STATE" "$(jq -nc --arg i "$SCORE_Q" \
  '{support: {type: "score", instructions: $i}}')"
try_request multi_question "$STATE" "$(jq -nc --arg g "$GPA_Q" --arg y "$YEAR_Q" \
  '{gpa_ok: {type: "choice", instructions: $g, options: {YES: "meets the minimum", NO: "does not meet the minimum"}},
    year_ok: {type: "choice", instructions: $y, options: {YES: "meets the minimum", NO: "does not meet the minimum"}}}')"
try_request classification "$STATE_QUESTION" "$(jq -nc \
  '{question_type: {type: "choice", instructions: "What type of question is this?", options: {
     DIRECT_INFO: "asks for a fact", PROCEDURAL: "asks how to do something", COMPARISON: "compares two things",
     POLICY: "asks which policy category applies", MULTI_CONDITION_DECISION: "asks for a decision that depends on several conditions",
     OUT_OF_SCOPE: "not about the organisation"}}}')"

# ---------------------------------------------------------------------------
section "5. Latency: 5 more calls with the first shape that worked"
if [ -n "$OK_BODY" ]; then
  times=()
  for i in 1 2 3 4 5; do
    read -r code secs < <(post_json "$LAYA_URL/v1/systemone" "$OK_BODY" "$D/latency-$i.json" 120)
    log "call $i: HTTP $code in ${secs}s"
    times+=("$secs")
  done
  result latency.shape "$OK_NAME"
  result latency.seconds "$(printf '%s\n' "${times[@]}" | awk '{ s += $1; if ($1 > m) m = $1 } END { if (NR) printf "avg %.3f, max %.3f over %d calls", s / NR, m, NR }')"
else
  result latency "skipped: no probe returned HTTP 200"
fi

finish laya
echo
echo "Also paste the server log, which shows laya-serve's options and the device it uses:"
echo "  docker compose -f compose.yml logs --tail 80 laya"
