---
"hephaestus": patch
---

Erasures and feedback composition no longer abort each other when they meet on the same results. An erasure after a disconnect, an opt-out or the end of a submitted version now briefly holds back the answers in that workspace. They wait and then continue. Operators can see how long each erasure holds them back in `conversation_context_fence_hold_seconds`.
