---
"hephaestus": minor
---

An instance admin can stop all work of Hephaestus at once. Running reviews end and keep the results that they have, no model is called, and nothing is sent. The stop also turns on silent mode. Conversations say that Hephaestus is paused. After the release, reviews that waited in the queue can start. Reviews that the stop ended do not start again. Silent mode stays on until an admin turns it off.

Use `PUT /api/admin/settings/emergency-stop` to stop, and `DELETE /api/admin/settings/emergency-stop` with `If-Match` to release. [Contain an incident](https://docs.hephaestus.build/admin/contain-an-incident) gives the steps.
