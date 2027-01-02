---
"hephaestus": minor
---

On the page of a review, a workspace admin who can open the work now reads the true reason why a workflow was skipped. For example, the AI choice of a person whose work it is does not allow a review. The reason never names a person. Everybody else reads only that the workflow was not reviewed, and that this says nothing about the work.

API clients: a workflow that an AI choice withholds now has the reason `AI_NOT_ALLOWED`. Before, it had `ROLE_UNAVAILABLE`. Lists, and a reader who may not read the true reason, get `NOT_REVIEWED`.
