package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Subscription;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * For every committed fixture: the subject that the adapter writes is one that the parser of the same provider reads,
 * and the sender names what {@code ConnectionLookup} compares. A subject that its parser refuses stays in the inbox,
 * and an event with another sender reaches nobody. The tests of one side alone see neither.
 */
class SubjectGrammarRoundTripTest extends BaseUnitTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path GITLAB_DIR = Paths.get("src/test/resources/integrations/gitlab");
    private static final Path GITHUB_DIR = Paths.get("src/test/resources/integrations/github");
    private static final Path OUTLINE_DIR = Paths.get("src/test/resources/integrations/outline");

    private static final GitHubSubjectKeyDeriver GITHUB = new GitHubSubjectKeyDeriver(
            new GitHubProperties(new GitHubProperties.App(42L, null, null, null, null, null)));
    private static final GitLabSubjectKeyDeriver GITLAB = new GitLabSubjectKeyDeriver();
    private static final OutlineSubjectKeyDeriver OUTLINE = new OutlineSubjectKeyDeriver(MAPPER);
    private static final GitHubSubjectParser GITHUB_PARSER = new GitHubSubjectParser();
    private static final GitLabSubjectParser GITLAB_PARSER = new GitLabSubjectParser();
    private static final OutlineSubjectParser OUTLINE_PARSER = new OutlineSubjectParser();

    static Stream<Path> gitlabFixtures() throws IOException {
        return listJson(GITLAB_DIR);
    }

    static Stream<Path> githubFixtures() throws IOException {
        return listJson(GITHUB_DIR);
    }

    static Stream<Path> outlineFixtures() throws IOException {
        return listJson(OUTLINE_DIR);
    }

    private static Stream<Path> listJson(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return Stream.empty();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList().stream();
        }
    }

    @ParameterizedTest(name = "GitLab fixture {0}")
    @MethodSource("gitlabFixtures")
    void shouldNameTheConnectionInTheSubjectOfEachGitLabFixture(Path fixture) throws IOException {
        String subject = GITLAB.deriveConnectionSubject(7L, MAPPER.readTree(Files.readAllBytes(fixture)));

        assertThat(subject).startsWith("gitlab.?connection.7.");
        assertThat(GITLAB_PARSER.parse(subject).kind()).isEqualTo(IntegrationKind.GITLAB);
    }

    /** The subject replaces the dots of a name, so only the sender carries the name as the monitors have it. */
    @ParameterizedTest(name = "GitHub fixture {0}")
    @MethodSource("githubFixtures")
    void shouldNameTheRepositoryOrTheAccountOfEachGitHubFixture(Path fixture) throws IOException {
        JsonNode payload = MAPPER.readTree(Files.readAllBytes(fixture));
        String owner = payload.path("repository").path("owner").path("login").asString("");
        String name = payload.path("repository").path("name").asString("");
        if (owner.isEmpty() || name.isEmpty()) return;
        String type = eventTypeFromFilename(fixture);

        var event = GITHUB.read(payload, Map.of("X-GitHub-Event", type));

        assertThat(GITHUB_PARSER.parse(event.subject()).kind()).isEqualTo(IntegrationKind.GITHUB);
        if (payload.path("installation").path("id").asLong(0) == 0) {
            assertThat(event.sender()).isNull();
            return;
        }
        boolean ofTheAccount = "repository".equals(type);
        assertThat(event.sender())
                .isInstanceOfSatisfying(
                        Installation.class,
                        sender -> assertThat(sender.work()).isEqualTo(new Work(owner, ofTheAccount ? null : name)));
        assertThat(event.subject())
                .startsWith("github." + owner.replace('.', '~') + "." + (ofTheAccount ? "?" : name.replace('.', '~')));
    }

    /** After a rename or a transfer no workspace monitors the name in the payload, so the account finds them. */
    @ParameterizedTest
    @ValueSource(strings = {"repository.renamed.json", "repository.transferred.json"})
    void shouldNameOnlyTheAccountWhenARepositoryGetsAnotherName(String name) throws IOException {
        JsonNode payload = MAPPER.readTree(Files.readAllBytes(GITHUB_DIR.resolve(name)));
        String owner = payload.path("repository").path("owner").path("login").asString("");

        var event = GITHUB.read(payload, Map.of("X-GitHub-Event", "repository"));

        assertThat(owner).isNotEmpty();
        assertThat(event.subject()).isEqualTo("github." + owner + ".?.repository");
        assertThat(event.sender())
                .isInstanceOfSatisfying(
                        Installation.class, sender -> assertThat(sender.work()).isEqualTo(new Work(owner, null)));
    }

    @ParameterizedTest(name = "Outline fixture {0}")
    @MethodSource("outlineFixtures")
    void shouldNameTheSubscriptionOfEachOutlineFixture(Path fixture) throws IOException {
        JsonNode payload = MAPPER.readTree(Files.readAllBytes(fixture));
        String subscription = payload.path("webhookSubscriptionId").asString("");
        if (subscription.isEmpty()) return;

        var event = OUTLINE.read(payload, "key/route");

        assertThat(OUTLINE_PARSER.parse(event.subject()).kind()).isEqualTo(IntegrationKind.OUTLINE);
        assertThat(event.subject()).startsWith("outline." + subscription + ".");
        assertThat(event.sender()).isEqualTo(new Subscription(subscription, "key/route"));
    }

    /** The connection holds the ID as Outline gave it, also when it has upper case. */
    @Test
    void shouldKeepTheCaseOfAnOutlineSubscription() throws IOException {
        var event = OUTLINE.read(
                MAPPER.readTree("{\"webhookSubscriptionId\":\"Sub-ABC-123\",\"event\":\"documents.update\"}"),
                "key/route");

        assertThat(event.subject()).isEqualTo("outline.Sub-ABC-123.documents~update");
        assertThat(event.sender()).isEqualTo(new Subscription("Sub-ABC-123", "key/route"));
    }

    private static String eventTypeFromFilename(Path fixture) {
        String name = fixture.getFileName().toString();
        if (name.endsWith(".json")) {
            name = name.substring(0, name.length() - ".json".length());
        }
        int dot = name.indexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }
}
