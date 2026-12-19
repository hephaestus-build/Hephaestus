---
"hephaestus": patch
---

A review whose feedback takes long to compose no longer closes as Partial with "we could not confirm where the feedback went" after one slow attempt. The composition's time limit now starts when it begins, not while it waits in the queue. It stops in time to record what it decided. If an attempt still runs out of time, another attempt continues from what was already decided, and each destination that no attempt reaches records why. The server log names the review each time.
