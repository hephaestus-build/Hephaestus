---
"hephaestus": patch
---

The agent image runs Node.js 26.15.1, and Hephaestus builds with it. Node.js 26 is the current long-term support release. A custom program of a practice can no longer open a network connection.

**Operators:** Deploy the server and agent images of this release together: the agent image's runtime contract is now 21. If you build your own agent image, rebuild it from this release. If you run tools from a checkout of this release (the managed-cluster preflight, the sandbox isolation gate, or `vp` commands), install the Node.js version that its `package.json` names first.
