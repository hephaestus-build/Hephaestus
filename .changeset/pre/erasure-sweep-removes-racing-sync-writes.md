---
"hephaestus": patch
---

A GitHub or GitLab sync that runs at the moment a person's erasure starts can no longer leave their profile or memberships behind. A sweep removes such data after the sync stores it, normally within seconds and at the latest at the next scheduled pass 15 minutes later, also while the erasure is still running or stopped, and erasure recovery opens access only after the sweep removed all of it. Two new alerts have rows in the operations runbook: `HephaestusPersonDataReerased` reports each repair, and `HephaestusPersonDataSweepStale` reports a sweep that has not finished for 30 minutes. The new setting `hephaestus.privacy.restricted-sweep.cron` changes the sweep's schedule.
