package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class ScmSyncProviderReplyArchTest extends HephaestusArchitectureTest {

    private static final Path SCM = Path.of("src/main/java/de/tum/cit/aet/hephaestus/integration/scm");
    // Connection setup, credential lifecycle, and feedback delivery have separate endpoint contracts.
    private static final Set<String> OTHER_OPERATIONS =
            Set.of("app", "connect", "credentials", "feedback", "workspace");
    private static final Set<String> TRANSPORT = Set.of(
            "GitHubGraphQlConfig.java",
            "GitLabGraphQlConfig.java",
            "GitLabRateLimitTracker.java",
            "GitLabTokenService.java",
            "GitLabWebhookClient.java");
    private static final Pattern RAW_REPLY = Pattern.compile("\\b(?:getStatusCode|statusCode|rawStatusCode)\\s*\\("
            + "|\\bWebClientResponseException\\.(?:NotFound|Forbidden|Unauthorized|TooManyRequests)\\b"
            + "|(?i)\\b(?:getFirst|get|header)\\s*\\(\\s*(?:HEADER_(?:RETRY_AFTER|RATE_(?:LIMIT|RESET|REMAINING))"
            + "|(?:HttpHeaders\\.)?RETRY_AFTER|\"(?:Retry-After|(?:X-)?RateLimit-[^\"]+)\")");

    @Test
    void syncReadersUseProviderReply() throws IOException {
        var violations = new ArrayList<String>();
        for (String provider : Set.of("github", "gitlab")) {
            Path root = SCM.resolve(provider);
            try (var files = Files.walk(root)) {
                for (Path file :
                        files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    if (OTHER_OPERATIONS.contains(
                                    root.relativize(file).getName(0).toString())
                            || TRANSPORT.contains(file.getFileName().toString())) continue;
                    String source = Files.readString(file).replaceAll("(?s)/\\*.*?\\*/", "");
                    if (file.getFileName().toString().equals("GitHubAccessReader.java")) {
                        // The collaborator endpoint grants access with exactly 204.
                        source = source.replace("response.getStatusCode().isSameCodeAs(HttpStatus.NO_CONTENT)", "");
                    }
                    var reads = RAW_REPLY.matcher(source);
                    while (reads.find()) violations.add(file.getFileName() + " reads " + reads.group());
                }
            }
        }
        assertThat(violations)
                .as("SCM sync reads classify provider responses through ProviderReply")
                .isEmpty();
    }
}
