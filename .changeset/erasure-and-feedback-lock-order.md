---
"hephaestus": patch
---

When an erasure and feedback composition meet on the same results, one now waits for the other. If the erasure goes first, the feedback is not written. If the feedback goes first, the erasure removes it too, or stops while a copy of it at the provider is not yet confirmed. An erasure after a disconnect, an opt-out or the end of a submitted version briefly holds back the answers in its workspace. They wait and then continue. A Slack opt-out does not wait for another erasure: it records the choice and deletes the messages at once, and it removes the conversation results when the other erasure ends. `conversation_context_fence_hold_seconds` shows how long each erasure holds back the answers, and `HephaestusConversationContextHeldLong` fires when a hold passes 60 seconds.
