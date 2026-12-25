---
"hephaestus": patch
---

A review that is requested while Hephaestus removes data from the workspace, such as the data of a deleted account, is now tried again a few times by itself when the removal takes longer than the request waits. Before, the request could end with a database conflict.
