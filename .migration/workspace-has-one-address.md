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
The pull-based deployment applies the file at its next run, so prepare the redirects below before you delete a value that was `true`.

**If the value was `false`,** do nothing more.

**If the value was `true`,** links to `<short name>.<host>` no longer reach Hephaestus after the upgrade.
This includes links in earlier email, Slack messages and provider comments.
Sign-in, OAuth callbacks and webhooks always used `<host>`, so they do not change.

To keep the old links, redirect each old host name in front of Hephaestus, at your proxy or at the Gateway.
The redirect is for links that people open, not for API clients or webhooks. Those must use `<host>`.
On one host with k3s, do these steps:

1. Keep the wildcard DNS record, the wildcard certificate and its DNS-01 issuer.
2. On each later run of the installer, pass the installed certificates with `--certificates FILE`. [Run the installer](https://docs.hephaestus.build/admin/k3s#2-run-the-installer) shows how to copy them.
   The installer refuses `--extra-host NAME` together with `--certificates`. If you use an extra host name, do these steps too:
   - In the route of `NAME`, add a second entry to `parentRefs` with `sectionName: websecure`. Keep the entry of the listener `NAME`.
   - In the file, add `NAME` to `dnsNames` of the certificate `hephaestus-tls`. The DNS-01 issuer must have access to the DNS zone of `NAME`.
   - Run the installer with the file and without `--extra-host NAME`.
   - Remove the entry of the listener `NAME` from the route.
3. Apply one route for each workspace. Replace `acme` and `hephaestus.example.com`.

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
         sectionName: websecure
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
               scheme: https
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
