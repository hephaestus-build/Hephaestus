---
"hephaestus": patch
---

The count of lost GitHub events (`github.webhook.unrecovered`) no longer says 0 when it is not known. It has no value after a check that did not read all webhook deliveries and found no lost event, and after 30 minutes without a successful check. The operations guide now lists what the scheduled sync brings back after a lost event.
