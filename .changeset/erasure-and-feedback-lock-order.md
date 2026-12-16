---
"hephaestus": patch
---

When an erasure and feedback composition meet on the same results, one now waits for the other and both finish. An erasure after a disconnect, an opt-out or the end of a submitted version briefly holds back the answers in its workspace. They wait and then continue. `conversation_context_fence_hold_seconds` shows how long each erasure holds them back, and `HephaestusConversationContextHeldLong` fires when a hold passes 60 seconds.
