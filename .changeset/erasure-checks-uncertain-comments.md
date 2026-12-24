---
"hephaestus": patch
---

When a data erasure waits for a comment whose delivery is uncertain, Hephaestus now checks the work itself, also in a suspended workspace. GitHub or GitLab can give no answer. The request then shows the pull or merge request, and an administrator can finish the erasure. If the administrator could not confirm that the comment is gone, the record says so. A workspace is no longer disconnected when its deletion stops for such a comment.
