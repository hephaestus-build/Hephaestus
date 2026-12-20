package de.tum.cit.aet.hephaestus.workspaces.addresses;

import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Public workspace hosts (ADR 0155). Operator procedure: {@code docs/admin/workspace-subdomains.mdx}.
 *
 * @param enabled Gives each workspace a host name under the base domain. The signed-in web app and the API stay on the
 *     instance host, so a workspace host redirects each path there. Prepare wildcard DNS and TLS before you turn it on.
 * @param baseDomain Domain under which each workspace host sits, such as hephaestus.build. It is the host of the web
 *     app URL: lowercase ASCII without a scheme, port or path, at most 189 characters. Required when the hosts are on.
 */
@ConfigurationProperties("hephaestus.workspace.public-hosts")
public record PublicWorkspaceHostProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String baseDomain) {
    private static final Pattern DOMAIN = Pattern.compile(
            "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\\.[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");

    public PublicWorkspaceHostProperties {
        if (enabled && (baseDomain.length() > 189 || !DOMAIN.matcher(baseDomain).matches())) {
            throw new IllegalArgumentException(
                    "Public workspace hosts need a lowercase ASCII DNS base domain without a scheme, port, or path.");
        }
    }
}
