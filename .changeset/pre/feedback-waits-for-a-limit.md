---
"hephaestus": patch
---

New feedback on a pull or merge request no longer fails when GitHub or GitLab limits the requests before the first write. It waits until the provider accepts requests again. Feedback that a review sends on its own is still withheld after two hours.
