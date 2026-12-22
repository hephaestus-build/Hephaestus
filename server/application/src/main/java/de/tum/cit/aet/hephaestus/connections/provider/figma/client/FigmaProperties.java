package de.tum.cit.aet.hephaestus.connections.provider.figma.client;

import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.env.Environment;

/**
 * @param apiBaseUrl HTTPS origin that receives the Figma bearer token. Only the dev profile without prod allows
 *                   HTTP on localhost or 127.0.0.1 for a local test server.
 */
@ConfigurationProperties(prefix = "hephaestus.integration.figma")
public record FigmaProperties(
        @DefaultValue("https://api.figma.com") String apiBaseUrl) {

    String origin(Environment environment) {
        return origin(apiBaseUrl, environment, "hephaestus.integration.figma.api-base-url");
    }

    static String origin(String apiBaseUrl, Environment environment, String property) {
        try {
            var uri = new URI(apiBaseUrl);
            String host = uri.getHost();
            boolean development = "http".equalsIgnoreCase(uri.getScheme())
                    && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host))
                    && environment.matchesProfiles("dev & !prod");
            if (host != null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || development)
                    && uri.getPort() != 0
                    && uri.getPort() <= 65535
                    && !apiBaseUrl.endsWith(":")
                    && uri.getRawUserInfo() == null
                    && "".equals(uri.getRawPath())
                    && uri.getRawQuery() == null
                    && uri.getRawFragment() == null) {
                return apiBaseUrl;
            }
        } catch (URISyntaxException invalid) {
            // The parser's message repeats the input, which can contain credentials.
        }
        throw new IllegalArgumentException(property + " requires an HTTPS origin or a local HTTP origin in dev");
    }
}
