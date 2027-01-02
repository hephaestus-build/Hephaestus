package de.tum.cit.aet.hephaestus.platform.security;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiSettings;
import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/** Public endpoint addresses use the configured API origin, independent of request headers. */
@Component
@NamedInterface("web")
public class PublicApiUrls {
    private final String baseUrl;
    private final String originUrl;

    public PublicApiUrls(PublicApiSettings settings) {
        this.baseUrl = settings.apiBaseUrl();
        this.originUrl = UriComponentsBuilder.fromUri(settings.issuer())
                .replacePath(null)
                .build()
                .toUriString();
    }

    public URI uri(String pathTemplate, Object... variables) {
        return build(OrganizationContext.publicAddress(URI.create(baseUrl)).toString(), pathTemplate, variables);
    }

    /** Receiver routes use the origin without the API proxy prefix. */
    public URI originUri(String pathTemplate, Object... variables) {
        return build(origin(), pathTemplate, variables);
    }

    /** Whether {@code url} has this server's public scheme, host and port. A URL that cannot be read has not. */
    public boolean hasOwnOrigin(@Nullable String url) {
        var own = ScmOrigin.of(origin());
        return own.isPresent() && own.equals(ScmOrigin.of(url));
    }

    /** The normalized origin of the installation itself, also while an organization on another host is bound. */
    public String installationOrigin() {
        return ScmOrigin.of(originUrl).orElse(originUrl);
    }

    /** A readable {@code url} with this server's public scheme, host and port in place of its own. */
    public String atOwnOrigin(String url) {
        int path = url.indexOf('/', url.indexOf("://") + 3);
        return path < 0 ? origin() : origin() + url.substring(path);
    }

    private String origin() {
        return OrganizationContext.publicAddress(URI.create(originUrl)).toString();
    }

    private static URI build(String base, String pathTemplate, Object... variables) {
        return UriComponentsBuilder.fromUriString(base)
                .path(pathTemplate)
                .encode()
                .buildAndExpand(variables)
                .toUri();
    }
}
