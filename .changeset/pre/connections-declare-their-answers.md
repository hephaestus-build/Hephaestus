---
"hephaestus": patch
---

The API specification names the errors that the Connections operations answer, such as 403 for a caller who is not an admin of the workspace.
It also gives the correct success status, 204, for the release of a provider resource.
A refused request to start or cancel a sync no longer carries fields that the specification does not name. Its `detail` still says what stands in the way.
