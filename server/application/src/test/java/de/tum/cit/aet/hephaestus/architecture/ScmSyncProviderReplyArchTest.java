package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class ScmSyncProviderReplyArchTest extends HephaestusArchitectureTest {

    private static final Path MAIN = Path.of("src/main/java/de/tum/cit/aet/hephaestus");
    // The status itself is the answer here: a collaborator (204), a moved issue (301),
    // a stored note (2xx), and a deleted issue (410).
    private static final Map<String, String> MEANT = Map.of(
            "GitHubAccessReader.java", "response.getStatusCode().isSameCodeAs(HttpStatus.NO_CONTENT)",
            "GitHubDeletedIssues.java", "catch (WebClientResponseException.Gone deleted)",
            "GitLabNotesApi.java", "answer.getStatusCode().is2xxSuccessful()");
    private static final Pattern RAW_REPLY =
            Pattern.compile("\\b(?:getStatusCode|getStatusText|statusCode|rawStatusCode)\\b"
                    + "|\\b(?:WebClientResponse|HttpClientError|HttpServerError)Exception\\.(?:[A-Z]\\w*|\\*)"
                    + "|\\b(?:HEADER_)?RETRY_AFTER\\b|\\bHEADER_RATE_(?:LIMIT|RESET|REMAINING)\\b"
                    + "|(?i)\"(?:Retry-After|(?:X-)?RateLimit-[^\"]+)\"");

    @Test
    void callersUseProviderReply() throws IOException {
        var violations = new ArrayList<String>();
        for (String folder : Set.of(
                "context/integrations/github/entities/items",
                "context/integrations/gitlab/entities/items",
                "context/integrations/github/sync/jobs",
                "context/integrations/gitlab/sync/jobs",
                "context/integrations/github/sync/webhooks",
                "context/integrations/gitlab/sync/webhooks",
                "operations/contributors",
                "context/integrations/github/queries/contributors",
                "context/commands/scm",
                "context/integrations/github/commands",
                "context/integrations/gitlab/commands")) {
            Path root = MAIN.resolve(folder);
            try (var files = Files.walk(root)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java"))
                        // The setup of a webhook asks for the status: no such hook, or no right to read it.
                        .filter(path -> !path.startsWith(root.resolve("ingress")))
                        .toList()) {
                    String source = Files.readString(file).replaceAll("(?s)/\\*.*?\\*/", "");
                    String meant = MEANT.get(file.getFileName().toString());
                    if (meant != null) source = source.replaceFirst(Pattern.quote(meant), "");
                    var reads = RAW_REPLY.matcher(source);
                    while (reads.find()) violations.add(file.getFileName() + " reads " + reads.group());
                }
            }
        }
        assertThat(violations)
                .as("Callers learn why a call to GitHub or GitLab failed from ProviderReply")
                .isEmpty();
    }
}
