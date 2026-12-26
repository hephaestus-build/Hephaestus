---
"hephaestus": patch
---

Activity finds its first date without reading all stored activity, so "All time" and the "History since" date load faster in large workspaces.
On the public activity page, both dates now also count merged pull requests. Before, "All time" could start after the first merge and leave that merge out.

The update replaces one index of the activity table with a larger one. No operator action is necessary.
