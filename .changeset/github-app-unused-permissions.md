---
"hephaestus": patch
---

A new GitHub App for Hephaestus asks for six fewer permissions. No feature uses Actions, Deployments, Merge queues, Dependabot alerts, Secret scanning alerts or Code scanning alerts, so the setup guide no longer requests them. If your App has these permissions, set each one to **No access** under **Permissions & events** in the App settings. Then select **Save changes**. The change applies at once to every installation, and no account owner has to approve it. To add one again later, each account owner must approve it. If the description of your App names deployment, merge-queue and security-alert signals, change it under **General**.
