---
"hephaestus": patch
---

A failed deletion of old Slack messages no longer goes unnoticed. The alert `HephaestusPrivacyJobFailing` fires for the new job `slack_message_retention` if the nightly deletion fails for a workspace on two days. The other workspaces still lose their old messages. The [runbook](https://docs.hephaestus.build/admin/production-operations-runbook#alert-response) gives the steps.
