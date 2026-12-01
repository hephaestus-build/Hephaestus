---
"hephaestus": patch
---

When a Slack channel is erased, an answer that Hephaestus was writing at the same time no longer keeps what the answer read from that channel. The erasure now waits for a write in progress and then removes what it copied, and a later write in that workspace starts again on the remaining data. A Slack reply whose answer was erased after the reply was prepared is no longer sent.
