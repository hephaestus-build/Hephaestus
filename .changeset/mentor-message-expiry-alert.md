---
"hephaestus": patch
---

Messages that you exchange with the mentor outside a workspace are deleted at the same age as feedback. The conversation retention job deletes them every 15 minutes. It reports as `mentor_message_retention` on the privacy-job metrics. The new alert `HephaestusMentorMessageRetentionFailing` fires when this deletion has had no success for about 90 minutes. `HephaestusPrivacyJobNotRunning` also covers it. See the production operations runbook for the response.
