---
"hephaestus": patch
---

A review result does not show an access key of a known form, such as a GitHub, GitLab or Slack token. This applies to the words of a new result, and to the quotes of the work on the result pages, in a trial, in a scan report and its SARIF file, and in a conversation. The result still names the file and the line. A password without a known form is not recognized. The web API no longer returns the digest of a quote (`quoteSha256`). Results stored before the upgrade are not changed. Replace a key that was committed in any case.
