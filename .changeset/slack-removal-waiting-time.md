---
"hephaestus": minor
---

When someone removes the Hephaestus app in Slack, or Slack revokes its token, Hephaestus still closes access and deletes the token at once. It now erases the workspace's Slack data 7 days later instead of at once, so a removal by mistake loses nothing. The **Slack** page of the workspace shows the date. Until then, Hephaestus does not use the data. A workspace admin can connect the same Slack workspace again to keep the data, or select **Erase now**. To connect a different Slack workspace before that date, they erase the data first. A person's own requests, such as an opt-out or an account deletion, do not wait for the date.

The upgrade needs no action. Hephaestus erases the data on that date also while Slack is off for the instance. If the erasure fails, the alert `HephaestusPrivacyJobFailing` fires for the new job `connection_erasure`. `HephaestusPrivacyJobNotRunning` covers the job too. A recovery manifest can now contain the kinds `CONNECTION_REMOVED` and `CONNECTION_KEPT`, as [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery) says.
