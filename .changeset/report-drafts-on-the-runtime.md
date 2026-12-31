---
"hephaestus": minor
---

The runtime drafts product feedback reports, with one call to the instance model and no sandbox.
Drafting now needs `hephaestus.runtime.url`. A report that waits for its draft during the upgrade goes on without one.
The draft outcomes `model_timeout`, `sandbox_unavailable` and `attempts_exhausted` no longer occur: a draft that runs out of time ends with `deadline`.
