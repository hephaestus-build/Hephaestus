---
"hephaestus": minor
---

Fix the cause before you replay a failed webhook event. Do not replay a GitLab event without valid proof of its webhook registration. It fails again. See [GitLab events from an earlier version](https://docs.hephaestus.build/admin/webhook-replay#gitlab-events-from-an-earlier-version).

The migration removes the GitHub installation ID, the GitLab group path and external headers such as `X-GitHub-*` and `X-Gitlab-*`. It discards incomplete or invalid GitLab webhook proofs. Hephaestus keeps those payloads and holds the events without a sender.

**Operators:** Stop every role before the migration. Start all roles on the new release only after success.

The upgrade stops before the first change set for any of these reasons:

- An unknown `Hephaestus-*` field, including a known name with a different case.
- A source URL over 2048 characters, a Slack author ID over 255 characters or a producer over 16 characters.
- An empty GitHub item, Outline document ID, Outline collection ID or Slack message source.
- A `traceparent`, `tracestate` or `baggage` value that is not a JSON string.

The migration also stops if the conversion loses a value that it must keep. Keep all roles stopped. Preserve the original data. Report the failure. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) before you retry.
