#### 🔴 Redistribute the Figma plugin with this release

- **When:** in the window
- **Action:** Build the Figma plugin from this release and [publish or share it again](https://github.com/hephaestus-build/Hephaestus/blob/main/figma-plugin/PUBLISHING.md), so that members get it when the server is upgraded.

The server now answers a connection that waits for approval with `202 Accepted`, not with an error. A plugin from an earlier release treats that answer as a failure, and this plugin does not understand the error that an earlier server sends. So until a member has the new plugin, connecting from Figma fails. A connection that already exists keeps working.
