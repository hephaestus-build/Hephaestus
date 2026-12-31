#### 🔴 Add the event `member_left_channel` to your Slack app

- **When:** after the upgrade
- **Action:** Add the bot event `member_left_channel` to your Slack app, or apply the manifest from [Connect Slack](https://docs.hephaestus.build/admin/connect-slack).

Hephaestus keeps which members of a monitored channel linked their Slack account.
Slack sends this event when a person leaves a channel. Hephaestus then removes the person from the members of the channel.

Without the event, the nightly Slack sync removes a person who left.
