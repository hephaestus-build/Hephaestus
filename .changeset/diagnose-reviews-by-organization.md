---
"hephaestus": minor
---

The database reader now uses views in the `diagnosis` schema. Query `diagnosis.review` for reviews and filter by `organization_id` to see one organization. The login can diagnose all organizations on the installation. Remove the diagnostic views before an upgrade and run `database-reader.sh` again when you need access.
