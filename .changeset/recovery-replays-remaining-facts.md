---
"hephaestus": minor
---

The erasure recovery after a restore now reapplies Slack opt-outs, removed repositories, ended workspace memberships and the removals of released research datasets. List these facts in the recovery manifest, as [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery) describes. A person who left a workspace stays out after the restore. A person whom the provider removed can still be added again. If the backup lacks the disclosure of a research release, the recovery log shows the status `COMPLETED_WITH_UNKNOWN_RELEASES`. The meter `hephaestus_privacy_recovery_releases_without_disclosure_total` counts those releases. A membership end that an earlier release recorded names no one who ended it. The recovery replays it as before, and the membership stays until you end it by hand.
