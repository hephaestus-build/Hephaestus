---
"hephaestus": patch
---

A release no longer stops reading its sources on a fixed date. Before, a release that you did not upgrade would stop using most sources for feedback delivery, conversations and evidence review from 3 August 2027, and for automated practice reviews from 1 October 2027. Earlier releases keep these dates, so upgrade from them before 3 August 2027.

The `source_governance_expiry_seconds` metric and the `SOURCE_AUTHORIZATION_EXPIRED` health reason are gone, so an alert on either no longer has data. The controller reviews source-use decisions on its own schedule.
