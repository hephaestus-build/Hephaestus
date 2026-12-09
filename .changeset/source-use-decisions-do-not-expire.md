---
"hephaestus": patch
---

A release no longer stops reading its sources on a fixed date. Before, a release that you did not upgrade would lose most of the sources for practice reviews after 3 August 2027. Earlier releases keep that date, so upgrade from them before then.

The `source_governance_expiry_seconds` metric and the `SOURCE_AUTHORIZATION_EXPIRED` health reason are gone, so an alert on either no longer has data. The controller reviews source-use decisions on its own schedule.
