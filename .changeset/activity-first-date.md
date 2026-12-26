---
"hephaestus": patch
---

The search for the first date of Activity, which "All time" and "History since" use, no longer gets slower as the stored activity grows.
On the public activity page, both dates now also count merged pull requests. Before, "All time" could start after the first merge and leave that merge out.

The update replaces one index of the activity table with a larger one. No operator action is necessary.
