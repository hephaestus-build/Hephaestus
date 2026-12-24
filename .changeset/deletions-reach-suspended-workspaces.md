---
"hephaestus": patch
---

If someone deletes a Slack message or channel while the workspace is suspended, Hephaestus now erases its copy at once. Before, the copy stayed until its retention period ended or a later sync found the deletion. If someone deletes a direct message while Hephaestus is storing it, Hephaestus now erases it too. A webhook event that waits for the resume of its workspace is now deleted after 30 days.
