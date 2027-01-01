---
"hephaestus": minor
---

The runtime drafts product feedback reports, with one call to the instance model and no sandbox.
Drafting now needs `hephaestus.runtime.url`.
The draft outcomes `model_timeout`, `sandbox_unavailable` and `attempts_exhausted` no longer occur: a draft that runs out of time ends with `deadline`.
