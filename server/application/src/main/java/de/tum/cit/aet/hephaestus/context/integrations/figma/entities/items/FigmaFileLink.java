package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Pattern;

/** A node ID remains stable when a frame moves. A title, path or position is never a substitute. */
record FigmaFileLink(String key, Optional<String> node, Optional<String> version) {
    private static final Pattern PATH = Pattern.compile("/(?:design|board|file)/([a-zA-Z0-9_-]{1,128})(?:/[^/]*)?/?");

    FigmaFileLink {
        FigmaApi.key(key);
        node.ifPresent(FigmaApi::nodeId);
        version.ifPresent(FigmaApi::key);
    }

    static Optional<FigmaFileLink> parse(URI uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"www.figma.com".equalsIgnoreCase(uri.getHost())
                || uri.getRawUserInfo() != null
                || uri.getPort() != -1
                || !uri.normalize().equals(uri)) return Optional.empty();
        var match = PATH.matcher(uri.getRawPath());
        if (!match.matches()) return Optional.empty();
        Optional<String> node = Optional.empty();
        Optional<String> version = Optional.empty();
        try {
            if (uri.getRawQuery() != null) {
                for (String pair : uri.getRawQuery().split("&", -1)) {
                    int split = pair.indexOf('=');
                    String name = decode(split < 0 ? pair : pair.substring(0, split));
                    String value = split < 0 ? "" : decode(pair.substring(split + 1));
                    if (name.equals("node-id")) {
                        if (node.isPresent()) return Optional.empty();
                        node = Optional.of(value.replace('-', ':'));
                    } else if (name.equals("version-id")) {
                        if (version.isPresent()) return Optional.empty();
                        version = Optional.of(value);
                    }
                }
            }
            return Optional.of(new FigmaFileLink(match.group(1), node, version));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    URI uri(String editorType) {
        String path = editorType.equals("figjam") ? "/board/" : "/design/";
        String query = node.map(id -> "?node-id=" + id.replace(':', '-')).orElse("");
        return FigmaApi.ORIGIN.resolve(path + key + "/Design" + query
                + version.map(id -> (query.isEmpty() ? "?" : "&") + "version-id=" + id)
                        .orElse(""));
    }
}
