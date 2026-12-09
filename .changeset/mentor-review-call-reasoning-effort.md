---
"hephaestus": patch
---

When the mentor answers a workspace's reviews, its model call now uses the model's **Reasoning effort**. Before, the call sent no effort, so the provider's default applied to it whatever the model's setting was. On a **Messages API (Anthropic)** model the mentor's call still sends no effort, as a feedback composition does.
