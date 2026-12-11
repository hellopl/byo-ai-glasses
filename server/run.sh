#!/bin/bash
# Runs the server in a loop (restarts it after a crash), for systems without systemd/launchd.
cd "$(dirname "$0")" || exit 1
while true; do
  node server.mjs >> server.log 2>&1
  sleep 5
done
