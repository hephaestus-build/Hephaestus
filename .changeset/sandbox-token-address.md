---
"hephaestus": patch
---

A sandbox's gateway credential now works only from the address that the sandbox used for its first call. A sandbox that a server of the previous release made ready is replaced at its next call to an upgraded server. The one-host installer now sets `kernel.yama.ptrace_scope` to 1 and refuses a kernel without Yama. `--check-platform` reports a node whose scope is lower.
