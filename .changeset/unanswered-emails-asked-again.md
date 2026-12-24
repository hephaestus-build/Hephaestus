---
"hephaestus": patch
---

The upgrade puts each email that the correction left as `UNANSWERED` back into the queue. Every 5 minutes, the correction asks about up to 50 emails of one repository, so `commit_identity_pending` rises after the upgrade and then falls. GitLab emails wait until their connection has a working token. You do not have to queue these emails again yourself. If you set `config.commitIdentityResolutionEnabled: false`, the emails wait until you turn the correction on again. To undo the change to the queue, restore the backup that you took before the upgrade.
