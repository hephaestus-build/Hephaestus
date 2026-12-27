---
"hephaestus": minor
---

A review can run a workflow package that checks several practices together.
Each practice keeps its own result, also when the package fails at another one.
If a package gives two different answers for a practice, none, or one that did not come from its review, that practice ends without a result and the review page says why.
The new stop reasons are `ANSWER_CONFLICT`, `ANSWER_MISSING` and `ANSWER_INVALID`.
No practice uses a package yet.
