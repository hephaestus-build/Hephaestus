package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.DeliveryRoute.Origin;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubSubjectKeyDeriverTest extends BaseUnitTest {

    private final GitHubSubjectKeyDeriver deriver = new GitHubSubjectKeyDeriver();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void buildsRepositorySubject() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");
        String subject = deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "pull_request"));

        assertThat(subject).isEqualTo("github.acme.web.pull_request");
    }

    @Test
    void buildsOrganizationSubjectWhenNoRepository() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"organization\":{\"login\":\"acme\"}}");
        String subject = deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "member"));

        assertThat(subject).isEqualTo("github.acme.?.member");
    }

    @Test
    void buildsInstallationSubjectWhenNeitherPresent() throws Exception {
        JsonNode payload = fixture("installation.created.json");
        String subject = deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "installation"));

        assertThat(subject).isEqualTo("github.?.?.installation");
    }

    @Test
    void repositoryLifecycleEventIsOrgScopedSoRenamesStillRoute() throws Exception {
        // The payload carries the NEW name; a repo-tier subject built from it would match neither the
        // monitored-repo filter (pinned to the OLD name) nor the org filter, so the event — and every
        // later event for that repo — would be silently ACK-dropped.
        JsonNode payload = objectMapper.readTree(
                "{\"action\":\"renamed\",\"repository\":{\"name\":\"web-renamed\",\"owner\":{\"login\":\"acme\"}}}");
        String subject = deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "repository"));

        assertThat(subject).isEqualTo("github.acme.?.repository");
    }

    @Test
    void repositoryLifecycleEventFallsBackToOrganizationLoginForOwner() throws Exception {
        JsonNode payload =
                objectMapper.readTree("{\"repository\":{\"name\":\"web\"},\"organization\":{\"login\":\"acme\"}}");
        String subject = deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "repository"));

        assertThat(subject).isEqualTo("github.acme.?.repository");
    }

    @Test
    void nonLifecycleEventsKeepTheRepositoryTier() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");

        assertThat(deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "issues")))
                .isEqualTo("github.acme.web.issues");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "installation.created.json",
                "installation.deleted.json",
                "installation.deleted-empty.json",
                "installation.suspend.json",
                "installation.unsuspend.json",
                "installation_repositories.added.json",
                "installation_repositories.removed.json",
                "installation_target.json",
                "installation_target_no_changes.json",
                "installation_target_user.json"
            })
    void acceptsTheProvidersInstallationControlPayloads(String file) throws Exception {
        String event =
                file.startsWith("installation_target") ? "installation_target" : file.substring(0, file.indexOf('.'));
        assertThat(deriver.deriveSubject(fixture(file), Map.of("X-GitHub-Event", event)))
                .isEqualTo("github.?.?." + event);
    }

    @Test
    void shouldKeepAnInstallationEventInTheOneOrderWhenItsPayloadNamesTheOrganization() throws Exception {
        ObjectNode payload = (ObjectNode) fixture("installation_target.json");
        payload.putObject("organization").put("login", "acme");

        assertThat(deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "installation_target")))
                .isEqualTo("github.?.?.installation_target");
    }

    @Test
    void shouldStoreOnlyTheInstallationThatTheSignedPayloadNames() throws Exception {
        assertThat(deriver.storedHeaders(objectMapper.readTree("{\"installation\":{\"id\":17}}")))
                .containsExactly(Map.entry(GitHubDeliveryRoute.INSTALLATION_ID, "17"));
        for (String id : new String[] {"0", "-1", "1.5", "\"17\"", "null", "99999999999999999999"}) {
            assertThat(deriver.storedHeaders(objectMapper.readTree("{\"installation\":{\"id\":" + id + "}}")))
                    .as(id)
                    .isEmpty();
        }
        assertThat(deriver.storedHeaders(objectMapper.readTree("{}"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"issues.opened.json", "pull_request.opened.json", "push.json"})
    void refusesWorkPayloadsRetaggedWithAnUnsignedInstallationControlHeader(String file) throws Exception {
        JsonNode payload = fixture(file);
        for (String event : new String[] {"installation", "installation_repositories", "installation_target"}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> deriver.deriveSubject(payload, Map.of("X-GitHub-Event", event)));
        }
    }

    @Test
    void shouldNotTreatACapitalizedInstallationHeaderOnWorkAsASystemControl() throws Exception {
        String subject = deriver.deriveSubject(fixture("issues.opened.json"), Map.of("X-GitHub-Event", "Installation"));

        assertThat(subject).endsWith(".Installation");
        assertThat(new GitHubDeliveryRoute(mock(WorkspaceEventScope.class)).origin(subject, Map.of()))
                .isEqualTo(new Origin.Refused("work-event-without-source"));
    }

    private JsonNode fixture(String file) throws Exception {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/github/" + file))) {
            return objectMapper.readTree(input);
        }
    }

    @Test
    void sanitizesDotsInTokens() throws Exception {
        JsonNode payload =
                objectMapper.readTree("{\"repository\":{\"name\":\"my.repo\",\"owner\":{\"login\":\"team.x\"}}}");
        String subject = deriver.deriveSubject(payload, Map.of("X-GitHub-Event", "push"));

        assertThat(subject).isEqualTo("github.team~x.my~repo.push");
    }

    @Test
    void missingEventHeaderBecomesPlaceholder() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");
        String subject = deriver.deriveSubject(payload, Map.of());

        assertThat(subject).isEqualTo("github.acme.web.?");
    }

    @Test
    void headerLookupIsCaseInsensitive() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");
        String subject = deriver.deriveSubject(payload, Map.of("x-github-event", "ping"));

        assertThat(subject).isEqualTo("github.acme.web.ping");
    }

    @Test
    void dedupKeyUsesDeliveryHeaderWhenPresent() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String key = deriver.deriveDedupKey(body, Map.of("X-GitHub-Delivery", "00000000-1111-2222-3333-444444444444"));

        assertThat(key).isEqualTo("github-00000000-1111-2222-3333-444444444444");
    }

    @Test
    void dedupKeyFallsBackToSha256WhenDeliveryMissing() {
        byte[] body = "{\"hello\":\"world\"}".getBytes(StandardCharsets.UTF_8);
        String key = deriver.deriveDedupKey(body, Map.of("X-GitHub-Event", "push"));

        assertThat(key).startsWith("github-");
        // Suffix is SHA-256 truncated to 32 hex characters.
        assertThat(key.substring("github-".length())).hasSize(32).matches("[0-9a-f]+");
    }

    @Test
    void dedupKeyIsDeterministicWhenFallingBack() {
        byte[] body = "{\"hello\":\"world\"}".getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = Map.of("X-GitHub-Event", "push");

        assertThat(deriver.deriveDedupKey(body, headers)).isEqualTo(deriver.deriveDedupKey(body, headers));
    }

    @Test
    void deriverIdentifiesAsGithubKind() {
        assertThat(deriver.kind()).isEqualTo(IntegrationKind.GITHUB);
    }
}
