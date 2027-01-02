package de.tum.cit.aet.hephaestus.platform.security;

import java.net.Inet6Address;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The origin two server URLs are compared by: lower-case scheme and host, one spelling per IPv6 address, and
 * a port only when it is not the scheme's default. So {@code HTTPS://GitLab.example.com:443/} matches
 * {@code https://gitlab.example.com}, and {@code [2606:4700:4700::1111]} matches
 * {@code [2606:4700:4700:0:0:0:0:1111]}, as they do for a browser's URL origin. Paths, queries and fragments
 * are dropped, so reject them where a URL enters, not here. Use {@link ServerAddress} for a stored address.
 */
public final class ScmOrigin {

    private ScmOrigin() {}

    /** The origin of {@code url}, or empty when it is blank, malformed, or has no comparable scheme and host. */
    public static Optional<String> of(@Nullable String url) {
        return parse(url, false);
    }

    /** Whether both URLs name one server. False when either has no comparable origin. */
    public static boolean same(@Nullable String url, @Nullable String other) {
        var origin = of(url);
        return origin.isPresent() && origin.equals(of(other));
    }

    /** At registration a server URL must name only an origin, with an optional trailing slash. */
    public static Optional<String> serverUrl(@Nullable String url) {
        return parse(url, true);
    }

    private static Optional<String> parse(@Nullable String url, boolean requireRoot) {
        if (url == null || url.isBlank()) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(url.trim());
            if (requireRoot
                    && (uri.getRawUserInfo() != null
                            || uri.getRawQuery() != null
                            || uri.getRawFragment() != null
                            || !("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath())))) {
                return Optional.empty();
            }
            return requireRoot ? ServerAddress.parse(url).map(ServerAddress::value) : origin(uri);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    static Optional<String> origin(URI uri) {
        if (uri.getScheme() == null || uri.getHost() == null) return Optional.empty();
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort =
                port == -1 || (port == 443 && "https".equals(scheme)) || (port == 80 && "http".equals(scheme));
        return host(uri.getHost()).map(host -> scheme + "://" + host + (defaultPort ? "" : ":" + port));
    }

    private static Optional<String> host(String host) {
        if (!host.startsWith("[")) {
            return Optional.of(host.toLowerCase(Locale.ROOT));
        }
        String literal = host.substring(1, host.length() - 1);
        if (literal.contains("%")) {
            return Optional.empty();
        }
        // An IPv4-mapped address comes back as IPv4, which a browser does not do, so it has no origin; nor does a zone
        // id, which a browser rejects.
        return HostAddresses.literal(literal)
                .filter(Inet6Address.class::isInstance)
                .map(address -> "[" + address.getHostAddress() + "]");
    }
}
