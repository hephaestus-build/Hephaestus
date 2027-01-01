---
"hephaestus": patch
---

A workspace admin can now save a Slack thread or an Outline document as a test case and use it until the history period ends. When the tool does not confirm that the admin can read the work, Hephaestus says so and saves no case.

A practice folder now holds its workflow in one file, `workflow.ts`. The import on the page accepts this file. Hephaestus names each other workflow file, so put helper functions and prompts in `workflow.ts`.

A saved test case stays usable after its work changed. A test reads the version that the case was saved with. If a person in the work changes their AI choice, save the case again.

When you save a practice folder and its workflow has a newer draft, Hephaestus tells you before it replaces that draft. An MCP client names the draft in `workflowBase`. Without it, the client gets the status 409.
