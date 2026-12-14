---
"hephaestus": patch
---

After a database restore, Hephaestus checks Slack before it resumes sending. It skips replies, notices, and consent announcements that Slack already has. If a found consent announcement has an older text, the channel shows **Activation failed**. Select **Retry activation** to post the current announcement.
