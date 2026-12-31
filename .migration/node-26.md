#### 🔴 Use Node.js 26 for the release's scripts

- **When:** before the window
- **Action:** Install Node.js 26.15.1 where you run tools from a checkout of this release: the managed-cluster preflight or `vp` commands.

Node.js 26 does not include Corepack.
To install the packages of the preflight, use the command in [Install on a managed cluster without cluster-admin](https://docs.hephaestus.build/admin/managed-cluster).
