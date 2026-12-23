---
"hephaestus": patch
---

A practice review now starts without the earlier result of the practice on the same work. A practice script gets only the inputs that its type declares. A script that reads any other field of its context finds `undefined` there.

**Admins with their own practice script:** the input `previous`, the earlier result of the practice on the same work, is gone. If your script reads `previous`, remove that part before you upgrade.

**Operators:** The server and the agent image must come from the same release. A review in an image of an earlier release stops before its first model call, and the runner names the reason.
