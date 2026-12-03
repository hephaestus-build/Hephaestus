#### 🔴 Drop ICMP echo requests from sandbox pods on each sandbox node

- **When:** after the upgrade
- **Action:** Add `podCidrs` and `serviceCidrs` to the host firewall configuration and apply it. On another cluster, add an equivalent node rule.

On a k3s host with the [host firewall policy](https://docs.hephaestus.build/admin/k3s#drop-icmp-echo-from-the-pod-network):

1. Add the Pod and Service networks of the cluster to `/etc/hephaestus/host-firewall.json`.
   The k3s defaults are `"podCidrs": ["10.42.0.0/16"]` and `"serviceCidrs": ["10.43.0.0/16"]`.
   The policy check reports an error until both keys are present.
2. From a trusted checkout of the release, install and enable `deploy/host-firewall/hephaestus-sandbox-icmp.service`.
   If the [firewall status timer](https://docs.hephaestus.build/admin/monitoring#check-the-host-firewall) runs, also install the new `scripts/host-firewall.ts` in `/usr/local/libexec/`.
3. Run `--apply` and then `--confirm` from a new VPN SSH session, as in [Apply a declared policy with recovery](https://docs.hephaestus.build/admin/k3s#apply-a-declared-policy-with-recovery).
   The last confirmed policy has no `podCidrs`, so the script cannot read it.
   This first change thus works as a first change: if you do not confirm it in time, recovery applies the VPN-only emergency firewall.

On another cluster, add a rule on each sandbox node that drops ICMP echo requests from the Pod network to destinations outside the Pod and Service networks.
See [Sandbox prerequisites](https://docs.hephaestus.build/admin/sandboxes#sandbox-prerequisites).
Then run the [sandbox isolation gate](https://docs.hephaestus.build/admin/sandboxes#sandbox-isolation-gate).
