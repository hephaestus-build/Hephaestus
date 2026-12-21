#### 🔴 Stop every role to upgrade the server and web app together for Practice reviews

- **When:** before the window, in the window, after the upgrade
- **Action:** Schedule a short [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades) outside peak hours. During the stop, upgrade the server and web app together. After the upgrade, ask admins to reload open Practice reviews tabs.

The Observations and Problems tabs and their counts leave out personal reviews to keep a person's learning history private.
Workspace admins and owners can still read operational findings and findings from teams they belong to.
People can read their own observations in their Practice profile.

If you use the Practice reviews API, expect shorter lists.
Requests for a personal result, problem or mark return 404.
So does a trace that starts at a personal review, result or problem.
Review traces of work and feedback leave out links to personal findings.
The Reviews tab, the details of a piece of work and its API trace still list personal reviews with counts by outcome.
Feedback details can still show the observations behind a piece of feedback.
Existing marks stay in history.
The stop keeps every server on the same access rule when the web app starts again.
This change needs no database migration.
