---
"hephaestus": minor
---

The API request that connects an integration now names its fields for each tool, and its answer is the connection, or the page where an admin must first approve it. That page comes with the time at which the request ends. The API reference has an example of each request.

The API answer for one connection no longer repeats its stored configuration.

When a request to connect an integration, change a connection, or start or cancel a sync leaves out a field, or sends a blank or too long value, the API answer now names the field. If the request leaves out the integration itself, or names one that is not offered, the answer does not name the field.

**Operators:** If your own program connects integrations through the API, or reads `config` from the answer for one connection, update it before the upgrade. The web app needs no change.
