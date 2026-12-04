#!/bin/sh
# Prints laya-serve's options to the container log (the spike needs them),
# then starts it listening on all interfaces, port 8000, so other containers can reach it.
# Extra options can be passed with the LAYA_ARGS environment variable.

echo "=== laya-serve --help ==="
laya-serve --help 2>&1 || true

if laya-serve --help 2>&1 | grep -q -- "--host"; then
  echo "=== starting: laya-serve --host 0.0.0.0 --port 8000 ${LAYA_ARGS} ==="
  # shellcheck disable=SC2086  # LAYA_ARGS is meant to split into separate options
  exec laya-serve --host 0.0.0.0 --port 8000 ${LAYA_ARGS}
fi

echo "=== laya-serve has no --host option; starting with its defaults (it may listen on 127.0.0.1 only) ==="
# shellcheck disable=SC2086
exec laya-serve ${LAYA_ARGS}
