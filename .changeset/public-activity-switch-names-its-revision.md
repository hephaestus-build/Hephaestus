---
"hephaestus": minor
---

When two instance admins change **Allow public activity pages** at the same time, the later change no longer overwrites the earlier one without notice. The page reads the current setting again and asks the admin to check it. The change and its entry in the audit log are now saved together, or not at all.

A script that sends `PUT /api/admin/settings/public-activity` must now send the ETag of the policy in `If-Match`. Without it, the server answers with the status 428. A change that starts from an older revision gets the status 412.
