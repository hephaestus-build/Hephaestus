---
"hephaestus": patch
---

When an erasure and feedback composition meet on the same results, one now waits for the other. If the erasure goes first, the feedback is not written. If the feedback goes first, the erasure removes it too, or stops while a copy of it at the provider is not yet confirmed. An erasure after a disconnect, an opt-out or the end of a submitted version briefly holds back the answers in its workspace. They wait and then continue. A Slack opt-out does not wait for another erasure or an answer in progress. It records the choice and deletes the messages at once. If it cannot remove the conversation results at once, it removes them shortly afterwards. This also holds when a sign-in merges the person's account into another account meanwhile. `conversation_context_fence_hold_seconds` shows how long each erasure holds back the answers, and `HephaestusConversationContextHeldLong` fires when a hold passes 60 seconds.
