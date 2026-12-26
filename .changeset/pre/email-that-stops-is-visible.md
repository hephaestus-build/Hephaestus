---
"hephaestus": minor
---

You now see when email stops leaving your instance, for example after the mail server password changed. **Instance settings → Email** shows what became of the last email and how many wait for another try. The new alert `HephaestusEmailNotSent` fires when attempts to send email fail and none succeeds. The [runbook](https://docs.hephaestus.build/admin/production-operations-runbook#alert-response) says what to do.
