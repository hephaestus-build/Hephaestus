---
"hephaestus": patch
---

When the model's output limit cuts the mentor's answer to a review, the review now ends with the outcome `OUTPUT_LIMIT` in `mentor_review_outcome_total`, not `ANSWER_INVALID`. A reasoning model can spend the whole limit on its reasoning. If this count grows, raise the model's **Max output tokens** or set a lower reasoning effort in **AI providers**.
