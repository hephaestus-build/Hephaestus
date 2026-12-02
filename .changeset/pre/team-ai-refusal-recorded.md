---
"hephaestus": patch
---

A team review that a model call was refused for, because the workspace has the team mentor off, now ends with that reason. Before, an admin who turned the team mentor back on in the seconds before the review closed could make it end as a failed run instead. Each check of the team mentor setting now takes at most two short database reads, however many items the review covers.
