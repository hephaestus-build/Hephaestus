#### 🔴 Stop every role before erasure keeps Outline documents

- **When:** in the window
- **Action:** Scale every server role to zero, then start the new release.

An erasure now keeps the title and text of each Outline document that the person wrote or edited, and removes only the person's name. The upgrade removes the Outline content step from every open erasure request. A server of the previous release fails a request that does not name that step. If both releases run at once, an open erasure can fail. Select **Resume** on such a request after the upgrade.
The upgrade also expires each ready data export that an open erasure can change, as a resume does. The person requests a new export.
