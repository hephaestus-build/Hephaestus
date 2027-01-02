---
"hephaestus": minor
---

A workspace now owns its practices. A new workspace starts with the practices that Hephaestus ships, and only its admins change them after that.

The catalog of practices is gone, and **Practice catalog** under **Instance administration** with it. Practice setup has no list of catalog practices, no catalog updates and no reset to the catalog. The upgrade deletes what instance admins changed in that catalog: their own practices, their edits and the excluded entries. Practices in workspaces stay as they are. The catalog of **Learning** still offers outcomes, activities and resources.

To give an own practice to a new workspace, export it from one workspace and create it in the other.

**API and MCP clients:** the operations under `/admin/practice-catalog`, `/practice-catalog/adoption` and `/practices/releases` are gone, and the reset of a practice and of a practice group. A practice and a practice group no longer have `catalogOrigin`. These MCP tools are gone: `list_catalog_practices`, `preview_catalog_practice`, `preview_catalog_group`, `preview_practice_reset`, `adopt_catalog_practice`, `adopt_catalog_group`, `list_practice_releases`, `get_practice_release`, `preview_practice_release`, `accept_practice_release`, `decline_practice_release` and `reset_practice`.
