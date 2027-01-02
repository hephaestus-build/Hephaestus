---
"hephaestus": minor
---

Reviews and conversations now call the provider that you saved on **AI models**, with the key that you saved there. You can also set **Input tokens per image** for a model there, and reviews then show it pictures.

**Operators:** Each provider must now serve the Chat Completions API of OpenAI. Hephaestus no longer offers the Responses API or the Messages API of Anthropic. Delete `HEPHAESTUS_RUNTIME_MODEL_BINDINGS` from the release Secret if you have it, and enter each provider and its key on **AI models**.
