---
"hephaestus": patch
---

A product report sent while silent mode is on now waits and reaches GitHub after you turn silent mode off. Before, it stopped after a few minutes with "destination unavailable" and needed **Retry**. The report says that silent mode holds it, for its reporter and for you. A waiting `/publish` command and a move to the private repository also finish after silent mode ends. Reports that already stopped still need **Retry**.
