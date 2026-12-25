#### 🔴 Use Node.js 26 for your own agent image and for the release's scripts

- **When:** before the window
- **Action:** Rebuild a custom agent image from this release. Install Node.js 26.15.1 where you run tools from a checkout of this release: the managed-cluster preflight, the sandbox isolation gate, or `vp` commands.

The agent image's runtime contract is now 21.
An image from the release needs no action when you deploy it with the server of the same release.
If you build your own agent image, verify that its `hephaestus.agent.runtime-contract` label is `21`.

Node.js 26 does not include Corepack.
To install the packages of the preflight, use the command in [Install on a managed cluster without cluster-admin](https://docs.hephaestus.build/admin/managed-cluster).
