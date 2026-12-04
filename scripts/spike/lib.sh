#!/usr/bin/env bash
# Shared helpers for the spike scripts. Sourced by ollama-spike.sh and laya-spike.sh, not run directly.
# Needs bash, curl and jq (the runner image has all three).

OUT_DIR="${OUT_DIR:-/spike/out}"
mkdir -p "$OUT_DIR"

SUMMARY_LINES=()

# section TITLE: print a heading.
section() { printf '\n=== %s ===\n' "$*"; }

# log TEXT: print a detail line (not part of the summary).
log() { printf '    %s\n' "$*"; }

# result KEY VALUE...: print a finding and keep it for the summary block.
result() {
  local key="$1"
  shift
  printf '  %-30s %s\n' "$key" "$*"
  SUMMARY_LINES+=("$key: $*")
}

# safe NAME: turn a model name like qwen3:8b into a file-name-safe string.
safe() { printf '%s' "$1" | tr -c 'A-Za-z0-9._-' '_'; }

# one_line FILE [MAX]: the first MAX bytes (default 600) of FILE on a single line.
one_line() { head -c "${2:-600}" "$1" 2>/dev/null | tr '\r\n\t' '   '; }

# status_of URL: the HTTP status of a GET, or 000 when nothing answers.
status_of() {
  curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$1" || true
}

# wait_for URL SECONDS: poll until something answers at URL. Returns 1 on timeout.
wait_for() {
  local url="$1" limit="$2" waited=0
  while [ "$(status_of "$url")" = "000" ]; do
    if [ "$waited" -ge "$limit" ]; then
      return 1
    fi
    if [ $((waited % 30)) -eq 0 ]; then
      log "waiting for $url (${waited}s of ${limit}s)"
    fi
    sleep 5
    waited=$((waited + 5))
  done
  return 0
}

# get_to URL OUTFILE [MAX_SECONDS]: GET URL into OUTFILE. Prints "CODE SECONDS".
get_to() {
  curl -s -o "$2" -w '%{http_code} %{time_total}\n' --max-time "${3:-30}" "$1" || true
}

# post_json URL BODY OUTFILE [MAX_SECONDS]: POST a JSON body. Prints "CODE SECONDS".
post_json() {
  printf '%s' "$2" | curl -s -o "$3" -w '%{http_code} %{time_total}\n' --max-time "${4:-300}" \
    -H 'Content-Type: application/json' --data-binary @- "$1" || true
}

# jq helpers for cosine similarity between two embedding vectors, rounded to 3 decimals.
# shellcheck disable=SC2034  # used by the scripts that source this file
JQ_COSINE='
def dot(a; b): [a, b] | transpose | map(.[0] * .[1]) | add;
def cos(a; b): dot(a; b) / ((dot(a; a) | sqrt) * (dot(b; b) | sqrt));
def r3: . * 1000 | round / 1000;
'

# finish NAME: print the summary block and save it to OUT_DIR/NAME-summary.txt.
finish() {
  local name="$1"
  local file="$OUT_DIR/$name-summary.txt"
  {
    echo
    echo "----- $name spike SUMMARY: paste everything from this line to the end line -----"
    echo "run.at: $(date -u '+%Y-%m-%dT%H:%M:%SZ')"
    echo "run.seconds: $SECONDS"
    if [ "${#SUMMARY_LINES[@]}" -gt 0 ]; then
      printf '%s\n' "${SUMMARY_LINES[@]}"
    fi
    echo "----- end of $name spike SUMMARY -----"
  } | tee "$file"
  echo "(also saved to $file)"
}
