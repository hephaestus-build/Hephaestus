---
"hephaestus": patch
---

The database now checks the server address, the provider IDs and the webhooks of each connection. Before, a wrong value there could stay unnoticed. The upgrade moves the stored webhooks and the credential of each connection without a loss.

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release cannot change a connection after the migration, because the database refuses the old form. If the migration stops because of a stored connection, the migration guide tells you how to find and correct it. A GitHub connection without an App ID gets the ID of the configured App at a start of the server. GitHub must list the installation for that App.
