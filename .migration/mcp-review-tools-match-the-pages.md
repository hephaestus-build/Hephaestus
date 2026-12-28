#### 🔴 Connect MCP clients that read practices again

- **When:** after the upgrade
- **Action:** Tell workspace admins to connect each MCP client that reads or changes practices again, once.

The upgrade ends the access of these clients. The review tools now return the output of a review step, which can quote code, and the earlier consent page said that the client cannot read source code.
The access that an admin approves now covers the observations of reviews, the feedback shared with people, and the answers that admins can read.

Until an admin connects the client again, Hephaestus refuses its calls. A client that only reads or drafts Mentoring Plans keeps its access.

While servers of the earlier release still run, a client can get access on the earlier consent page.
If you approved a client during the upgrade, disconnect it and connect it again after the upgrade.
[Connect a client to a workspace](https://docs.hephaestus.build/admin/mcp-clients#connect-a-client-to-a-workspace) has the steps.
