#### 🔴 Update the server before you distribute the new Figma plugin

- **When:** after the upgrade
- **Action:** Build the Figma plugin from this release and distribute it only after the server runs this release.

The plugin of this release reads two new fields of a review: whether the review has closed, and why it shows no observation.
A server of an earlier release does not send them, so the new plugin cannot read its reviews.
A plugin of an earlier release keeps working with the new server.
