---
"hephaestus": patch
---

A practice whose result check failed or timed out on the host now stops as unavailable, and the review tries it again up to its retry limit. Before, it stopped as wrong format, which blamed the model's answer for a failure of the host.
