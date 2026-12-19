---
"hephaestus": patch
---

Hephaestus now answers when its model spends the whole output limit on thinking before it writes a reply: if the model has a reasoning effort, Hephaestus asks it once more with the effort `none`. If the model again writes no reply, or has no reasoning effort, the reply fails as before, and the person can try again. For a model that thinks on every call, set a reasoning effort, such as Low. Operators can read `conversation_turn_completed_total` by its new `detail` label, such as `detail="output_limit"`, to see why replies fail.
