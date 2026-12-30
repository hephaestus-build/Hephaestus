---
"hephaestus": minor
---

Operators can see when a model provider throttles or fails calls.
The metric `llm_provider_calls_ended_total` counts ended model calls by provider and outcome.
The alert `HephaestusModelProviderFailing` fires when half of the calls to a provider of the instance are throttled or fail.
