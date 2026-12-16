---
"hephaestus": patch
---

The review trace now shows when work waits because Hephaestus may not read it yet, for example in a paused Slack channel.
When the hold ends before the event expires, Hephaestus reviews the work on its next retry.
