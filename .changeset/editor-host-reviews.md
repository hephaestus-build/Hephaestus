---
"hephaestus": minor
---

In the Figma plugin, team members can ask for the review of a version that their team project submitted, and read that review. The plugin lists only the team projects of workspaces where team mentoring is on. The plugin lists the team project's work, each with its newest version and the status of its latest review. The plugin shows the same review as the team's review page, with the newest observations and the element that each observation cites. If the work is withdrawn, expires, or is removed, the review shows **Evidence no longer available**. Review requests from the plugin and from Hephaestus share one hourly limit for each person. Each account can read reviews and team project work in the plugin 120 times a minute. Operators can change this limit with `HEPHAESTUS_RATE_LIMIT_HOST_REVIEW_READ_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_HOST_REVIEW_READ_PERIOD`.
