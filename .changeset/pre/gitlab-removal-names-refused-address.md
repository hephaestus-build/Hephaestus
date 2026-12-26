---
"hephaestus": patch
---

Hephaestus cannot remove a webhook on a private GitLab host that the operator took off the list. The log and the metric now name this reason. The metric has the outcome `address_refused`.
