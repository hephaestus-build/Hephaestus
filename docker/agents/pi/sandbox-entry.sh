#!/bin/sh
# The entrypoint of a sandbox. The claim can pass the sandbox token only in the environment. Every process of the
# sandbox's user can read the first process's environment from /proc/1/environ, and Node cannot replace the
# environment it started with. So this script runs the driver without the token in its environment and gives it the
# token on standard input (pi-agent-sandbox.ts `takeCredential`). The Node.js options are those of every holder
# (`CREDENTIAL_HOLDER_NODE_OPTIONS`).
set -eu
# A core file of a process that holds the token would hold the token too, readable by every process of the user.
# shellcheck disable=SC3045 # dash, the image's /bin/sh, implements ulimit -c and sets the soft and the hard limit.
ulimit -c 0
exec env -u HEPHAESTUS_SANDBOX_TOKEN node --disable-sigusr1 --no-global-search-paths /opt/pi-sdk/driver.js <<TOKEN
${HEPHAESTUS_SANDBOX_TOKEN}
TOKEN
