---
"hephaestus": minor
---

Hephaestus now tests whether reviews can require a model's tool call when you add a model, turn on an untested one, change its connection's key, or start a server. Before, only **Test tool choice** ran the test, so most models stayed untested and their reviews let the model decide. A test that does not finish keeps the model **Not tested** and names the cause, such as the key or the budget. Both model tables mark **Not tested** and **The model decides**, and the new `llm_review_models_unforced_tool_choice` gauge counts such review models. Each test sends two short requests that your provider can charge for.
