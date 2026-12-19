---
"hephaestus": minor
---

The repository readers alert no longer reports a missed sync when GitHub or GitLab refuses a credential or GitHub suspends an installation. The reader count shows the connection problem, including for repositories that already waited before the upgrade. After repair, sync keeps the scheduled retry time for unavailable repositories.

**Operators:** Stop every role for a short off-peak upgrade. Run the migration before you start the new release.
