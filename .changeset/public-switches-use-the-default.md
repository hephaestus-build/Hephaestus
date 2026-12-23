---
"hephaestus": minor
---

Instance admins can remove their saved choice for public activity pages and for Hephaestus in numbers. The default of the server then applies again. A script that sends `PUT /api/admin/settings/public-activity` must now send the ETag of the policy in `If-Match`. Without it, the server answers with the status 428. A change that starts from an older revision gets the status 412, so an admin no longer overwrites the choice of another admin for public activity pages.
