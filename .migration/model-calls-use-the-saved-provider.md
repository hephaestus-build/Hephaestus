#### 🔴 Enter each AI provider with a Chat Completions endpoint

- **When:** after the upgrade
- **Action:** On **AI models**, enter each provider, its key and its models. The endpoint must serve the Chat Completions API.

Hephaestus no longer offers the Responses API of OpenAI or the Messages API of Anthropic.
To use a model that serves only one of them, put a gateway in front of it that serves the Chat Completions API.
[Connect an AI provider](https://docs.hephaestus.build/admin/ai-providers) gives the steps.

No deployment Secret holds a provider key now. Delete `HEPHAESTUS_RUNTIME_MODEL_BINDINGS` from the release Secret if you have it.
