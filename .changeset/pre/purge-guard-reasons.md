---
"hephaestus": patch
---

The server log now shows which check stopped workspace erasure.
You can distinguish an unresolved feedback copy from a review, a sync or an open research dataset.
For an unresolved copy, the API now returns the title `Workspace lifecycle violation` instead of `Conflict`.
The status stays 409 and the web app shows the same reason.
