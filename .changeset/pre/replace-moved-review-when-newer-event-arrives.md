---
"hephaestus": patch
---

A new push to a pull request now replaces its older queued review at once, and the review of the new push joins the queue right away. Before, the new push waited until the older review reached the front of the queue and only then queued its own review, so feedback on busy pull requests came late or not at all.
