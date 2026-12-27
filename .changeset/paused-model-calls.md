---
"hephaestus": patch
---

When Hephaestus pauses calls to a failing AI provider, a review that met only this pause no longer uses up a retry. A team review whose last try by the mentor met this pause now ends as provider unavailable. The paused call costs nothing and shows as one call at $0 in AI usage. When Hephaestus itself stops a model call because the call lost its place in the model call pool, the recorded failure is now `capacity_lease_ended` and no longer names the provider. A review that loses its place after an answer started, but before its first text or tool call, now uses up a retry if it gets no other answer.
