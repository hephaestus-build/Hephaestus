---
"hephaestus": minor
---

A feedback card on your Profile says in one line where Hephaestus also commented, and when, with a link to the comment. It replaces the section **Copy on the work**, which you had to open and which asked the server again for each card.

For API clients: `GET /workspaces/{slug}/practices/feedback/{feedbackId}/card` is gone. Each card of `GET /workspaces/{slug}/practices/feedback/practice-page` has `comment` instead of `copy`, with the work, the time, the address and `removable`. The field `withdrawn` is gone, and the kind `COPY_ONLY` is now `COMMENT_ONLY`.
