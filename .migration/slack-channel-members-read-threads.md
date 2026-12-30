#### 🔴 Post the notice about who can read threads in the monitored Slack channels

- **When:** after the upgrade
- **Action:** In each workspace that monitors Slack channels, ask a workspace admin to post the notice about who can read threads in every monitored channel.

This applies only if a workspace monitored Slack channels before the upgrade.
A channel that an admin starts to monitor after the upgrade gets the notice at once.

The admin reads the exact text and the number of channels before Hephaestus posts the notice.
Hephaestus does not post it without the admin.
If the post fails in a channel, the admin sees it for that channel and can post the notice again.

Until Slack confirms the notice in a channel, only the people who wrote in a thread can read it in Hephaestus.
After that, every member of the workspace whose linked Slack account can open the channel can read its threads.
A person who does not agree can turn off the use of their messages in the Slack settings or in the channel notice.
