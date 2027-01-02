---
"hephaestus": minor
---

A review now runs the workflows that are on for its kind of work, and each workflow ends with its answers or with one reason. Workspace admins can turn a workflow on and off, or only some of the events that start it. A review that was asked for before goes on, and a workflow that is on again does not catch up older work. An event on a draft starts no review, and reviews no longer wait for the checks of the head commit. In the Figma plugin, a member chooses workflows instead of practices.

An admin who writes a practice decides on its page whether Hephaestus also checks work against it, and which kind of work. This makes a workflow that follows the practice: each new text of the practice applies to the next review. A practice that no workflow asks about is only for reading, and its page says so.

**Operators:** The metric `practice_review_items_ended_total` is replaced by `practice_review_workflows_ended_total`. Change your own dashboards and alerts that read the old name. Update the Figma plugin together with the server, because it now reads `host/workflows` and sends the keys of the workflows.
