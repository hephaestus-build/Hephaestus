---
"hephaestus": minor
---

Adds **Review repository** to **Practice reviews**. A workspace admin or owner chooses a monitored repository and a budget, and Hephaestus reviews its default branch once. The **Scans** page goes away. Its reviews are on the **Reviews** tab with all other reviews, and the report opens from the review.

A review of a repository now also uses the practices about the repository itself, such as a practice on its license. Each such practice adds one observation to each review of a repository, also to the reviews that a recurring check starts. A comparison of two reviews no longer lists the other evidence, which was always unknown.

The routes under `/workspaces/{workspaceSlug}/practices/scans` are removed:

- `POST /practices/scans` is now `POST /practices/reviews`. The body has `repositoryItemId` and `budgetUsd`, and each review uses every practice that reviews repositories. It answers with `reviewId`, and no longer with the whole scan.
- `GET /practices/scans` is now `GET /practices/reviews?kind=SCAN`.
- `GET /practices/scans/{scanId}` is now `GET /practices/reviews/{reviewId}`.
- `PATCH /practices/scans/{scanId}/status` is now `POST /practices/reviews/{reviewId}/cancel`.
- `GET /practices/scans/{scanId}/report`, `/report/items`, `/report/problems` and `/report/sarif` are now under `/practices/reviews/{reviewId}/report`.

Error answers name `reviewId` and `activeReviewId` in place of `scanId` and `activeScanId`, and the SARIF file names `reviewId`.

The report body changes too. It no longer embeds the scan summary or `complete`; it has `reviewId`, `status`, `ref`, `requestedBy` and `budgetUsd`, and the review itself comes from `GET /practices/reviews/{reviewId}`. A review schedule no longer has `setupId`. A review and its comparison with an earlier one no longer have `evidence`, and the comparison no longer has the difference `UNKNOWN`.
