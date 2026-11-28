---
---

No user-visible change yet: no release creates team reviews. When one does, the model proxy refuses each call of a team review that no team AI rule permits, also on a retry and on a composer's replayed answer. The run stops, and `llm_proxy_refused_total` counts the call with `refusal="team_ai_not_permitted"`.
