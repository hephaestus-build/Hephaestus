---
"hephaestus": minor
---

Practices now have one place, **Learning**. There you read a practice, and workspace admins write, publish and archive it. On the page of a practice, an admin also turns on or off whether Hephaestus checks work against it.

**Practice setup** is gone, with practice groups, feedback modes, the **Post on the work** switch, and the download and import of practice files. Under **Mentoring** and on each connection, the switches for shared and private conversations decide where Hephaestus gives feedback.

The upgrade does not take over the practices of a workspace. [Install 1.0](https://docs.hephaestus.build/admin/upgrade-to-1-0) says how to keep their texts.

**API and MCP clients:** The operations under `/practices` for practices, drafts, versions and settings, `/practice-drafts`, `/practice-groups` and `/practice-settings` are gone. Use the operations under `/learning`. The MCP tools for practices and practice settings are gone. Use the tools for Learning, such as `list_learning_entries`, `save_learning_draft` and `publish_learning_draft`. A client asks for the same permissions as before.
