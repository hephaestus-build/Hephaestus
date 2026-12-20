---
"hephaestus": patch
---

A Slack opt-out fact in the privacy journal (`SLACK_PARTICIPANT_WITHDRAWN`) now lists its Slack users in `slackUserIds`, so one opt-out on the settings page records one fact for all Slack accounts of the person in a Slack workspace. Recovery still reads the `slackUserId` of a fact from an earlier release, so you need not change a backup or a restore.
