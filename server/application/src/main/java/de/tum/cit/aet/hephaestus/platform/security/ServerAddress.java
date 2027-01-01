package de.tum.cit.aet.hephaestus.platform.security;

import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The address stored for an integration server. A path can identify a different installation on the same host. */
public record ServerAddress(String value) {
    public ServerAddress {
        var uri = URI.create(value.trim());
        var origin = ScmOrigin.origin(uri).orElseThrow(() -> new IllegalArgumentException("Invalid server address"));
        if (uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || uri.getPort() > 65535
                || uri.getPort() == 0
                || !(origin.startsWith("https://") || origin.startsWith("http://"))) {
            throw new IllegalArgumentException("Invalid server address");
        }
        String path = uri.getRawPath();
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') end--;
        value = origin + path.substring(0, end);
        if (value.length() > 512) throw new IllegalArgumentException("Server address is too long");
    }

    /** OIDC subjects belong to the exact issuer string, including a final slash (OpenID Connect Core § 5.7). */
    public static String forProvider(String type, String url) {
        return "OIDC".equals(type) ? url.trim() : new ServerAddress(url).value();
    }

    public static Optional<ServerAddress> parse(@Nullable String url) {
        if (url == null) return Optional.empty();
        try {
            return Optional.of(new ServerAddress(url));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    public static boolean same(@Nullable String first, @Nullable String second) {
        var address = parse(first);
        return address.isPresent() && address.equals(parse(second));
    }

    public static Optional<String> lookup(String type, @Nullable String url) {
        if ("OIDC".equals(type))
            return Optional.ofNullable(url)
                    .filter(value -> ScmOrigin.of(value).isPresent())
                    .map(String::trim);
        return parse(url).map(ServerAddress::value);
    }
}
