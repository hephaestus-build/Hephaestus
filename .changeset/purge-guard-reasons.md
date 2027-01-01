---
"hephaestus": patch
---

The server log now shows which check stopped workspace erasure.
You can distinguish a feedback copy that is being written from a review, a sync or an open research dataset.
For such a copy, the API now returns the title `Workspace lifecycle violation` instead of `Conflict`.
The status stays 409 and the web app shows the same reason.
