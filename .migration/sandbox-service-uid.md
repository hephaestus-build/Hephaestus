#### 🔴 Check sandbox labels and clients

- **When:** before the window
- **Action:** If you exclude sandbox labels from Cilium identities, add the UID exclusion. Check that custom clients accept both selector requirements.

On Cilium or GKE Dataplane V2 clusters with sandbox identity exclusions, add `k8s:!^agents\.x-k8s\.io/sandbox-uid$` to the existing exclusions.
Clients that read `Sandbox.status.selector` must accept both the name hash and the UID. Refresh cached selectors after the upgrade.

The controller labels existing Pods before it updates Service selectors. Routing can pause while EndpointSlices and DNS converge.
If you manage the controller separately, stop the old version before you start 1.0.14.
