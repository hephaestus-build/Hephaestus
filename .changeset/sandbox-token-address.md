---
"hephaestus": patch
---

A sandbox's gateway credential now works only from the address that the sandbox used for its first call. A sandbox that is live during the upgrade is replaced at its next call. The one-host installer now sets `kernel.yama.ptrace_scope` to 1 and refuses a kernel without Yama. `--check-platform` reports a node whose scope is lower.
