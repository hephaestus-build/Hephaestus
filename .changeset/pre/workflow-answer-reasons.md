---
"hephaestus": minor
---

A review can run a workflow package that checks several practices together.
Each practice keeps its own result, also when the package fails at another one.
If the package stops for a technical reason, the review runs it one more time for the practices that failed.
A practice that the package did not finish gets no result, and its reason says when the package is the cause.
