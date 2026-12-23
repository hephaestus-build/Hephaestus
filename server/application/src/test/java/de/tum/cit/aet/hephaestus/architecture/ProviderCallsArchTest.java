package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Connections offers the one client for each provider. It knows the token and the limits, so no other code builds a
 * client or sets a header with a token. The test reads the source, because the compiler copies the constant
 * {@code HttpHeaders.AUTHORIZATION} into each class.
 */
class ProviderCallsArchTest extends HephaestusArchitectureTest {

    private static final Path SOURCES = Path.of("src/main/java/de/tum/cit/aet/hephaestus");

    private static final List<Path> GITLAB_CALLERS =
            List.of(SOURCES.resolve("work/scm/gitlab"), SOURCES.resolve("delivery/scm/gitlab"));

    /** The GraphQL client is still here. */
    private static final Set<Path> GRAPHQL =
            Set.of(SOURCES.resolve("work/scm/gitlab/common"), SOURCES.resolve("work/scm/gitlab/credentials"));

    private static final Pattern OWN_CLIENT = Pattern.compile(
            "\\b(?:GitLabWebClients|WebClient|RestClient|RestTemplate|HttpClient|clientFor)\\b"
                    + "|\\bAUTHORIZATION\\b|(?i:\"(?:authorization|private-token|job-token)\")|\\bset(?:Bearer|Basic)Auth\\b");

    @Test
    void shouldCallGitLabOnlyThroughTheClientOfConnections() throws IOException {
        var violations = new ArrayList<String>();
        for (Path callers : GITLAB_CALLERS) {
            try (var files = Files.walk(callers)) {
                for (Path file :
                        files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    if (GRAPHQL.stream().anyMatch(file::startsWith)) continue;
                    ownClients(Files.readString(file))
                            .forEach(found -> violations.add(file.getFileName() + " uses " + found));
                }
            }
        }
        assertThat(violations)
                .as("a call to GitLab goes through GitLabCalls, which knows the token and the limits")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "this.http = webClients.builder().build(); private final WebClient http;",
                "java.net.http.HttpClient.newHttpClient()",
                "var client = endpoints.clientFor(server);",
                ".header(AUTHORIZATION, \"Bearer \" + token)",
                ".header(\"Authorization\", \"Bearer \" + token)",
                ".header(\"PRIVATE-TOKEN\", token)",
                ".headers(headers -> headers.setBearerAuth(token))",
            })
    void shouldSeeEachFormOfAnOwnClient(String source) {
        assertThat(ownClients(source)).isNotEmpty();
    }

    @Test
    void shouldAllowToReadARefusal() {
        assertThat(ownClients("/* a WebClient */ catch (WebClientResponseException refusal) { } // AUTHORIZATION"))
                .isEmpty();
    }

    private static List<String> ownClients(String source) {
        String code = source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//.*", "");
        return OWN_CLIENT.matcher(code).results().map(found -> found.group()).toList();
    }
}
