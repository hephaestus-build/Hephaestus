package de.tum.cit.aet.hephaestus.platform.security;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.net.URI;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.EqualsAndHashCode;
import org.jspecify.annotations.Nullable;

/** The address stored for an integration server. A path can identify a different installation on the same host. */
@EqualsAndHashCode
public final class ServerAddress {
    private final String value;

    private ServerAddress(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    /** The database checks the stored spelling. Never rewrite an OIDC issuer on the way out. */
    @Converter
    public static class Storage implements AttributeConverter<ServerAddress, String> {
        @Override
        public @Nullable String convertToDatabaseColumn(@Nullable ServerAddress address) {
            return address == null ? null : address.value;
        }

        @Override
        public @Nullable ServerAddress convertToEntityAttribute(@Nullable String value) {
            return value == null ? null : new ServerAddress(value);
        }
    }

    // A separator or another escape after decoding can change which installation receives a request.
    private static final Pattern AMBIGUOUS_PATH = Pattern.compile("(?i)%(?:2f|5c|25[0-9a-f]{2})");

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static ServerAddress of(String value) {
        var uri = URI.create(value.trim());
        String origin = checkedOrigin(uri);
        String path = uri.getRawPath();
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') end--;
        String stored = origin + path.substring(0, end);
        if (stored.length() > 512) throw new IllegalArgumentException("Server address is too long");
        return new ServerAddress(stored);
    }

    private static String checkedOrigin(URI uri) {
        var origin = ScmOrigin.origin(uri).orElseThrow(() -> new IllegalArgumentException("Invalid server address"));
        if (uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || uri.getPort() > 65535
                || uri.getPort() == 0
                || !(origin.startsWith("https://") || origin.startsWith("http://"))) {
            throw new IllegalArgumentException("Invalid server address");
        }
        return origin;
    }

    /** A credential may follow a repository path below this installation, without changing its origin. */
    public boolean contains(@Nullable String url) {
        if (url == null) return false;
        try {
            var uri = URI.create(url);
            String target = checkedOrigin(uri) + uri.getRawPath();
            if (!target.startsWith(value + "/") || target.endsWith("/")) return false;

            if (AMBIGUOUS_PATH.matcher(uri.getRawPath()).find()) return false;
            for (String segment : uri.getPath().substring(1).split("/", -1)) {
                if (segment.isBlank() || segment.equals(".") || segment.equals("..")) return false;
            }
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** OIDC subjects belong to the exact issuer string, including a final slash (OpenID Connect Core § 5.7). */
    public static ServerAddress forProvider(String type, String url) {
        if (!"OIDC".equals(type)) return of(url);
        return lookup(type, url).orElseThrow(() -> new IllegalArgumentException("Invalid issuer"));
    }

    public static Optional<ServerAddress> parse(@Nullable String url) {
        if (url == null) return Optional.empty();
        try {
            return Optional.of(of(url));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    public boolean matches(@Nullable String url) {
        return parse(url).filter(this::equals).isPresent();
    }

    public static boolean same(@Nullable String first, @Nullable String second) {
        var address = parse(first);
        return address.isPresent() && address.equals(parse(second));
    }

    public static Optional<ServerAddress> lookup(String type, @Nullable String url) {
        if ("OIDC".equals(type))
            return Optional.ofNullable(url)
                    .filter(value -> ScmOrigin.of(value).isPresent())
                    .map(String::trim)
                    .map(ServerAddress::new);
        return parse(url);
    }
}
