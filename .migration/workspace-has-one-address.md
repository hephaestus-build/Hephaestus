#### 🔴 Remove `publicWorkspaceHosts` from the site values

- **When:** before the window, after the upgrade
- **Action:** Delete `publicWorkspaceHosts` from `site.yaml`, also when it is `false`. If it was `true`, add a redirect of your own for the old links, or tell your users the new addresses.

A workspace has one address: `<host>/w/<short name>`. The chart refuses the removed value.

| Where | Before | After |
| --- | --- | --- |
| Site values | `publicWorkspaceHosts.enabled` | removed |
| Installer option | `--public-workspace-hosts` | removed |
| Installer option | `--dns01-issuer` | removed |
| Environment variable | `HEPHAESTUS_WORKSPACE_PUBLIC_HOSTS_ENABLED` | removed |
| Environment variable | `HEPHAESTUS_WORKSPACE_PUBLIC_HOSTS_BASE_DOMAIN` | removed |

**Before the upgrade,** delete the value from `site.yaml`. With the pull-based deployment, delete it from `/etc/hephaestus/chart.yaml`.
The installer of earlier releases wrote the value into each new `site.yaml`, so look for it on every host.
The running release also accepts a file without it, and then has no workspace hosts.

**If the value was `false`,** do nothing more.

**If the value was `true`,** links to `<short name>.<host>` no longer reach Hephaestus after the upgrade.
This includes links in earlier email, Slack messages and provider comments.
Sign-in, OAuth callbacks and webhooks always used `<host>`, so they do not change.

To keep the old links, redirect each old host name in front of Hephaestus, at your proxy or at the Gateway.
On one host with k3s, do these steps for each workspace:

1. Keep the DNS record of the old host name.
2. Run the installer with `--extra-host <short name>.<host>`, as [Extra host names](https://docs.hephaestus.build/admin/k3s#extra-host-names) describes.
3. Attach this route to the new listener. Replace `acme` and `hephaestus.example.com`.

   ```yaml
   apiVersion: gateway.networking.k8s.io/v1
   kind: HTTPRoute
   metadata:
     name: acme-redirect
     namespace: traefik
   spec:
     parentRefs:
       - name: traefik-gateway
         namespace: traefik
         sectionName: acme.hephaestus.example.com
     hostnames:
       - acme.hephaestus.example.com
     rules:
       - matches:
           - path:
               type: PathPrefix
               value: /
         filters:
           - type: RequestRedirect
             requestRedirect:
               hostname: hephaestus.example.com
               path:
                 type: ReplacePrefixMatch
                 replacePrefixMatch: /w/acme
               statusCode: 301
   ```

4. Check one old link: `curl -sI https://acme.hephaestus.example.com/activity` answers with `location: https://hephaestus.example.com/w/acme/activity`.

If you keep no old links, remove the wildcard DNS record.
On one host with k3s, run the installer with `--standard-certificates` for a certificate of `<host>` alone. `Let's Encrypt` must then reach the host on port 80.
Remove the DNS-01 issuer and its DNS credential when nothing else uses them.
If the host has no path from the internet on port 80, keep your certificate and pass its manifest with `--certificates FILE`.
