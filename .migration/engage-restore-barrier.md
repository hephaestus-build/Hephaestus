#### 🔴 Check delivery permissions before you start the server

- **When:** before the window, in the window
- **Action:** Remove calls to the retired settings. Keep external access blocked until you verify the permissions for reviews, conversations and delivery.

The server no longer has the endpoints `/api/admin/settings/silent-mode` and `/api/admin/settings/emergency-stop`.
A new installation does not start with a delivery block.
Check the organization settings and each workspace's **Post on the work** setting before you connect live destinations.
Keep clones isolated from live providers and mail relays.
If you suspect an incident, follow the [containment procedure](https://docs.hephaestus.build/admin/contain-an-incident#stop-the-server).

After a database restore, [check the restored sends](https://docs.hephaestus.build/admin/reconcile-after-restore) before an instance admin releases the hold.
A completed check does not resume work.
