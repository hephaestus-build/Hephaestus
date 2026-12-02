---
"hephaestus": minor
---

Hephaestus removes browser strings from product feedback reports and deletes the strings stored in earlier reports. Reports and person-data exports still include the message, page route, and Hephaestus release.

**Operators:** Stop every role before the migration, then start all roles on the new release. If you have an API client that sends product feedback, remove `userAgent` from its request body before it uses the new release.
