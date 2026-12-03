#### 🔴 Drop ICMP echo requests from sandbox pods on each sandbox node

- **When:** after the upgrade
- **Action:** Add `podCidrs` and `serviceCidrs` to the host firewall configuration, install the sandbox ICMP unit, and run `--apply`. On another cluster, add an equivalent node rule.

On a k3s host with the [host firewall policy](https://docs.hephaestus.build/admin/k3s#drop-icmp-echo-from-the-pod-network):

1. Add the Pod and Service networks of the cluster to `/etc/hephaestus/host-firewall.json`.
   The k3s defaults are `"podCidrs": ["10.42.0.0/16"]` and `"serviceCidrs": ["10.43.0.0/16"]`.
   While both keys are missing, the policy check reports the drift reason `sandbox_icmp`, and `--apply` refuses to start.
   With only one of the two keys, the script refuses the configuration, and the status report shows `check_error`.
2. From a trusted checkout of the release, install and enable `deploy/host-firewall/hephaestus-sandbox-icmp.service`.
   If the [firewall status timer](https://docs.hephaestus.build/admin/monitoring#check-the-host-firewall) runs, also install the new `scripts/host-firewall.ts` in `/usr/local/libexec/`.
3. Run `--apply`, as in [Apply a declared policy with recovery](https://docs.hephaestus.build/admin/k3s#apply-a-declared-policy-with-recovery).
   If UFW already matches the policy, `--apply` only loads the sandbox ICMP table and records the confirmed policy. `--confirm` is not necessary.
   If the policy also changes UFW, confirm the change from a new VPN SSH session.
   If you do not confirm it in time, recovery rebuilds the policy that you confirmed before the upgrade, without the sandbox ICMP table.

On another cluster, add a rule on each sandbox node that drops ICMP echo requests from the Pod network to destinations outside the Pod and Service networks.
See [Sandbox prerequisites](https://docs.hephaestus.build/admin/sandboxes#sandbox-prerequisites).
