---
"hephaestus": patch
---

The agent sandbox no longer keeps its gateway credential in any process environment. Each sandbox program receives it on standard input, so commands that the agent runs cannot read it under gVisor, or under runc with a Yama ptrace scope of 1 or higher.

**Operators:** Deploy the server and agent images of this release together: the agent image's runtime contract is now 20. If you build your own agent image, rebuild it from this release. On sandbox nodes with the default runtime instead of gVisor, keep `kernel.yama.ptrace_scope` at 1 or higher.
