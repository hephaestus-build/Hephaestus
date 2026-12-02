---
"hephaestus": patch
---

Reviews no longer stop starting after a server upgrade. When a review sandbox exited during a rollout, its sandbox stayed reserved until its shutdown time. Meanwhile no review that used the same model started. Hephaestus now releases a sandbox as soon as Kubernetes reports that it finished, so waiting reviews start again within one cleanup pass.
