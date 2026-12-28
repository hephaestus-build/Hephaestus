#### 🔴 Connect MCP clients that read practices again

- **When:** after the upgrade
- **Action:** Tell workspace admins to connect each MCP client that reads or changes practices again, once.

The upgrade ends the access of these clients. The review tools now return the output of a review step, which can quote code, and the earlier consent page said that the client cannot read source code.
The access that an admin approves now covers the observations of reviews, the feedback shared with people, and the answers that admins can read.

Until an admin connects the client again, Hephaestus refuses its calls.

A client that an admin approves during the upgrade, or on a page that they opened before it, can keep access from the earlier consent page: disconnect such a client and connect it again.
[Connect a client to a workspace](https://docs.hephaestus.build/admin/mcp-clients#connect-a-client-to-a-workspace) has the steps.
