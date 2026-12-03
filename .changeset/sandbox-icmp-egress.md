---
"hephaestus": patch
---

Sandbox pods can no longer send ICMP echo requests outside the cluster.

**Operators:** On a k3s host, add `podCidrs` and `serviceCidrs` to `/etc/hephaestus/host-firewall.json`. Install and enable `hephaestus-sandbox-icmp.service`, then run the host firewall `--apply`. Run `--confirm` only if the policy also changes UFW. On another cluster, add a node rule that drops ICMP echo requests from sandbox pods to destinations outside the cluster.
