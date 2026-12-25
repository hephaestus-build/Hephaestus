---
"hephaestus": minor
---

Nobody withdraws or restores feedback by hand any more. To take a comment back, a workspace admin marks the wrong observation as incorrect. A developer selects **Disagree** and also removes the comment.

As a workspace admin, you no longer have **Withdraw feedback** and **Restore feedback**. You cannot take back feedback from a personal review, or feedback with a right observation and wrong words. Someone with the right to do so must delete that comment in GitHub or GitLab.

On your Practice profile, **Copy on the work** no longer has **Withdraw**, **Put the copy back on the work** or **Post these exact words**. It still shows the state of the copy, with its words or a link to it. A comment that you withdrew earlier stays off your work, and you cannot put it back. A copy that missed its deadline is not posted any more. A card that shows only its copy has no way to remove the comment.

Feedback that was withdrawn before stays hidden, and its history stays. **Retry withdrawal** and **Check delivery** stay.

**Operators:** Stop every role before the upgrade. The upgrade closes each command on a feedback card that is still open. The metric `practice_card_commands_total` and the alert `HephaestusCardCommandsRefused` end, so remove them from your own dashboards and alert rules.

**Integrators:** The API loses `POST /workspaces/{workspaceSlug}/practices/reviews/feedback/{feedbackId}/decisions` and the two routes under `/workspaces/{workspaceSlug}/practices/feedback/{feedbackId}/card/commands`. A feedback card no longer has `revision`, `allowedCommands` and `pendingCommand`, and the details of a piece of feedback for admins no longer have `contentDigest`. The problem types `feedback-withheld` and `card-command-rejected` are gone. `GET` on the decisions still lists the earlier withdrawals and restorations.
