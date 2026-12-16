---
"hephaestus": minor
---

A disagreement with feedback is now yours alone. You can disagree without giving a reason. Workspace admins no longer see a disagreement, its reason, when you gave it, or that it exists, and the Practice reviews lists lose their **Disagreement** filter. This applies to every disagreement given before this release too. A disagreement still stops later reviews of the same work from raising that point again.

**Operators:** This release is a short stopped upgrade: stop every role before the migration, and start only servers of the new release. Roll forward instead of back. See the upgrade note "Stop every role before private disagreements". The `practice_feedback_settled_total` metric and the `feedback.copy.settled` log line now report the reasons `reacted_disagree`, `reacted_not_applicable`, `composer_withheld`, `nothing_new` and `repeats_delivered_note` as `not_sent_again`. Update any dashboard or query that reads the old values.

API clients receive `ReviewFeedback`, `ReviewFeedbackDetail`, `ReviewProblem`, and `ReviewProblemDetail` without `disagreedAt`. `ReviewResultDetail` no longer includes `disagreements`. Call `getOwnFeedbackResponse` to read your own answer to delivered feedback.
