---
"hephaestus": patch
---

An admin's retry of failed feedback posts a comment only when GitHub or GitLab never took it before. When Hephaestus started to post a comment and a later check of the work does not find it, the feedback stays Unconfirmed, and Hephaestus does not post the comment again, because a person can have removed it. The developer's card names an admin check only when there is still something to check. Feedback whose comment was not found does not keep the alert about stalled feedback on. Feedback that failed before this upgrade can no longer be retried if Hephaestus had started to post it.
