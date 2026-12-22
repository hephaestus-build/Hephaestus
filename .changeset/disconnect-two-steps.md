---
"hephaestus": minor
---

A disconnect of GitHub, GitLab, Slack or Outline now ends access first and then erases the data. A problem during the erasure no longer keeps the connection alive: access is gone at once, and Hephaestus tries the erasure again every ten minutes. Until the data is erased, the workspace cannot connect that integration again.

The alert `HephaestusPrivacyJobFailing` with the job `connection_erasure` now also names a disconnect whose data is still stored. The runbook row gives the steps.
