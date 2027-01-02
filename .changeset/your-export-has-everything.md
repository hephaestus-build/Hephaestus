---
"hephaestus": minor
---

**Settings → Account → Export data** now gives you one file with everything that Hephaestus stores about you. New in it are all Checks of your work, feedback that was withdrawn or never sent, your activity, and copies of your work and messages from connected tools. The file leaves out what other people wrote, and says so at the top. A finished export also ends when one of your workspaces is deleted.

An instance admin no longer delivers records to a person: **Deliver to the person** and **Records for your access request** are gone. If someone with an account asks for their data, ask them to export it. In the API, the routes for person data deliveries and the field `deliveredAt` are gone, and the export file has `schemaVersion` 4.0 with the new fields `leftOut` and `stores`.
