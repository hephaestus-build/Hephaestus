---
"hephaestus": patch
---

GitHub and GitLab commit processing no longer attributes a commit to an erased person again. It stores them as no author, committer or contributor. GitHub commit enrichment can find an erased person among a commit's authors or its committer. It then keeps that commit's text and signer as the erasure left them. This change does not repair commit links or text that an earlier release stored. A push, a sync or a local Git capture can still store commit text without a link.
