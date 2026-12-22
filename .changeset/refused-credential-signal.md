---
"hephaestus": minor
---

Operators now see when GitHub, GitLab, Slack or Outline refuses the token or API key of a workspace. The metric `integration_connection_attention` counts the connections that wait for an admin, and the alert `HephaestusConnectionCredentialRefused` fires after one hour. The runbook shows how to find the workspaces. Before, only the owners and admins of the workspace could get an email.

For a refused Slack token or Outline API key, the owners and admins now get an email too. If Slack answers that the token was revoked, Hephaestus also starts the check that a removal notice starts, so a late or lost notice no longer keeps a removed app connected. If Slack confirms the end of the token, Hephaestus disconnects Slack and deletes the stored Slack data of the workspace later, as after a notice. After a restore, a connection from before the restore only counts as refused.
