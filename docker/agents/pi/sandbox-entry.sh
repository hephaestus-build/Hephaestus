#!/bin/sh
# The entrypoint of a sandbox. The claim can pass the sandbox token only in the environment. Every process of the
# sandbox's user can read the first process's environment from /proc/1/environ, and Node cannot replace the
# environment it started with. So this script runs the driver without the token in its environment and gives it the
# token on standard input (pi-agent-sandbox.ts `takeCredential`). Without --disable-sigusr1, a signal from a tool would
# open the driver's inspector.
set -eu
exec env -u HEPHAESTUS_SANDBOX_TOKEN node --disable-sigusr1 /opt/pi-sdk/driver.js <<TOKEN
${HEPHAESTUS_SANDBOX_TOKEN}
TOKEN
