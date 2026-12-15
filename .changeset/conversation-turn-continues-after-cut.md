---
"hephaestus": patch
---

Hephaestus now answers when its model spends the whole output limit on thinking before it writes a reply: it asks the model once more, with the least thinking. If the model again writes no reply, the reply fails as before. Operators can read `conversation_turn_completed_total` by its new `detail` label, such as `detail="output_limit"`, to see why replies fail.
