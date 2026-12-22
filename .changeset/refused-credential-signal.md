---
"hephaestus": minor
---

Operators now see when GitHub or GitLab refuses the token of a workspace. The metric `integration_connection_attention` counts the connections that wait for an admin, and the alert `HephaestusConnectionCredentialRefused` fires after one hour. The runbook shows how to find the workspaces. Before, only the owners and admins of the workspace could get an email.
