---
"hephaestus": minor
---

An event of an item now has the same name in every tool, such as `opened`, `new_version`, `merged` or `ci_completed`. Before, the name also contained the kind of the item, such as `scm.pull_request.opened`. The item itself says its kind. The choice of review events in a practice shows each event once, with the tools that can send it.

**Authors of practices:** the kinds of work in `practice.md` are now `pull_request`, `issue`, `thread` and `document`. They replace `scm.pull_request`, `scm.issue`, `chat.thread` and `docs.document`. A practice about reviewers uses `pull_request` in place of `scm.pull_request_review`.

Use the new names of these events:

- `ready_for_review` for `ready`
- `new_version` for `synchronized` and `updated`
- `review_submitted` for `submitted`
- `ci_completed` for `checks_completed`
