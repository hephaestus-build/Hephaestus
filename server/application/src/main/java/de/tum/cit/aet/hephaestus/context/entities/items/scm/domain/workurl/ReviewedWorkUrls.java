package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the address of a provider page into the piece of reviewed work it shows — and nothing more. The
 * address is never dereferenced: no request, no redirect, no DNS lookup, so what it names is decided by
 * its text alone and then proven against what Hephaestus already mirrored.
 *
 * <p>Check the page origin against the connection before asking its adapter to interpret the path.
 */
public final class ReviewedWorkUrls {

    /** A structurally sound HTTPS address: its normalized origin and its path segments, each decoded once. */
    public record Page(String origin, List<String> segments) {
        public Page {
            segments = List.copyOf(segments);
        }
    }

    /** The work a supported page shows, named as inside its provider: repository path, kind and number. */
    public record WorkAddress(String repositoryName, ItemKind kind, int number) {}

    private static final String HTTPS = "https";
    private static final int DEFAULT_HTTPS_PORT = 443;
    private static final int MAX_PORT = 65_535;

    /**
     * The simulator of the {@code e2e} profile answers here with plain HTTP. No other server of a connection has such an
     * address, because {@code ScmServerEndpointPolicy} refuses it.
     */
    private static final Pattern SIMULATOR = Pattern.compile("http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}");

    /** Positive, no leading zero, and short enough that it cannot overflow an {@code int} unnoticed. */
    private static final Pattern NUMBER = Pattern.compile("[1-9][0-9]{0,9}");

    private ReviewedWorkUrls() {}

    /**
     * Empty when {@code url} is not an absolute HTTPS address with a clean path. Query and fragment are cut
     * before parsing: they never take part in identity, and a browser leaves characters in them that a
     * strict URI parser would otherwise reject.
     */
    public static Optional<Page> page(String url) {
        if (url.chars().anyMatch(c -> isControl(c) || c == '\\')) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(url.substring(0, endOfPath(url)));
        } catch (URISyntaxException malformed) {
            return Optional.empty();
        }
        if (!uri.isAbsolute() || uri.isOpaque() || uri.getRawUserInfo() != null) {
            return Optional.empty();
        }
        String rawPath = uri.getRawPath();
        if (rawPath == null || !rawPath.startsWith("/")) {
            return Optional.empty();
        }
        Optional<String> origin = origin(uri);
        Optional<List<String>> segments = segments(rawPath);
        if (origin.isEmpty() || segments.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Page(origin.get(), segments.get()));
    }

    /** A provider matches only links on its connection's own origin. */
    public static Optional<Page> page(URI origin, URI link) {
        return configuredOrigin(origin.toString())
                .flatMap(server -> page(link.toString()).filter(page -> server.equals(page.origin())));
    }

    /**
     * The origin of a configured provider server, normalized the way {@link #page} normalizes a page's.
     * Empty when the configured value is not a bare HTTPS origin, in which case no page can match it.
     */
    public static Optional<String> configuredOrigin(String serverUrl) {
        URI uri;
        try {
            uri = new URI(serverUrl);
        } catch (URISyntaxException malformed) {
            return Optional.empty();
        }
        if (!uri.isAbsolute()
                || uri.isOpaque()
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            return Optional.empty();
        }
        String rawPath = uri.getRawPath();
        if (rawPath != null && !rawPath.isEmpty() && !rawPath.equals("/")) {
            return Optional.empty();
        }
        return origin(uri);
    }

    public static Optional<Integer> number(String segment) {
        if (!NUMBER.matcher(segment).matches()) {
            return Optional.empty();
        }
        long value = Long.parseLong(segment);
        return value > Integer.MAX_VALUE ? Optional.empty() : Optional.of((int) value);
    }

    /**
     * Lowercase scheme and host, the default HTTPS port dropped and any other kept. Hosts are compared
     * whole, never by suffix. A registry-based authority (no parseable host) has no origin.
     */
    private static Optional<String> origin(URI uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        String written = scheme + "://" + uri.getRawAuthority();
        if (SIMULATOR.matcher(written).matches()) {
            return Optional.of(written);
        }
        if (scheme == null || !scheme.toLowerCase(Locale.ROOT).equals(HTTPS) || host == null || host.isEmpty()) {
            return Optional.empty();
        }
        int port = uri.getPort();
        if (port == 0 || port > MAX_PORT) {
            return Optional.empty();
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        return Optional.of(
                port == -1 || port == DEFAULT_HTTPS_PORT
                        ? HTTPS + "://" + normalizedHost
                        : HTTPS + "://" + normalizedHost + ":" + port);
    }

    /** One trailing slash is tolerated; an empty segment anywhere else is not a path any provider serves. */
    private static Optional<List<String>> segments(String rawPath) {
        String path = rawPath.substring(1);
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (path.isEmpty()) {
            return Optional.empty();
        }
        List<String> decoded = new ArrayList<>();
        for (String raw : path.split("/", -1)) {
            Optional<String> segment = decodeSegment(raw);
            if (segment.isEmpty()) {
                return Optional.empty();
            }
            decoded.add(segment.get());
        }
        return Optional.of(decoded);
    }

    /**
     * Percent-decodes one raw segment exactly once, as path decoding does ({@code +} stays {@code +}),
     * and strictly as UTF-8. A segment that decodes to a delimiter, a percent sign (a second layer of
     * encoding), a control character or a dot segment is refused rather than normalized: normalizing it
     * could walk into another project.
     */
    private static Optional<String> decodeSegment(String raw) {
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length);
        for (int i = 0; i < bytes.length; i++) {
            byte b = bytes[i];
            if (b != '%') {
                out.write(b);
                continue;
            }
            if (i + 2 >= bytes.length) {
                return Optional.empty();
            }
            int high = Character.digit(bytes[i + 1], 16);
            int low = Character.digit(bytes[i + 2], 16);
            if (high < 0 || low < 0) {
                return Optional.empty();
            }
            out.write((high << 4) | low);
            i += 2;
        }
        String decoded;
        try {
            decoded = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(out.toByteArray()))
                    .toString();
        } catch (CharacterCodingException malformed) {
            return Optional.empty();
        }
        if (decoded.equals(".")
                || decoded.equals("..")
                || decoded.chars().anyMatch(c -> isControl(c) || c == '/' || c == '\\' || c == '%')) {
            return Optional.empty();
        }
        return Optional.of(decoded);
    }

    private static int endOfPath(String url) {
        int query = url.indexOf('?');
        int fragment = url.indexOf('#');
        if (query < 0) {
            return fragment < 0 ? url.length() : fragment;
        }
        return fragment < 0 ? query : Math.min(query, fragment);
    }

    private static boolean isControl(int c) {
        return c < 0x20 || c == 0x7F;
    }
}
