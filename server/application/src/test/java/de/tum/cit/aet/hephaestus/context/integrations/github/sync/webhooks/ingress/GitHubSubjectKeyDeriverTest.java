package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubSubjectKeyDeriverTest extends BaseUnitTest {

    private final GitHubSubjectKeyDeriver deriver = new GitHubSubjectKeyDeriver(
            new GitHubProperties(new GitHubProperties.App(42L, null, null, null, null, null)));
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void buildsRepositorySubject() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");
        String subject =
                deriver.read(payload, Map.of("X-GitHub-Event", "pull_request")).subject();

        assertThat(subject).isEqualTo("github.acme.web.pull_request");
    }

    @Test
    void buildsOrganizationSubjectWhenNoRepository() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"organization\":{\"login\":\"acme\"}}");
        String subject =
                deriver.read(payload, Map.of("X-GitHub-Event", "member")).subject();

        assertThat(subject).isEqualTo("github.acme.?.member");
    }

    @Test
    void buildsInstallationSubjectWhenNeitherPresent() throws Exception {
        JsonNode payload = fixture("installation.created.json");
        String subject =
                deriver.read(payload, Map.of("X-GitHub-Event", "installation")).subject();

        assertThat(subject).isEqualTo("github.?.?.installation");
    }

    @Test
    void repositoryLifecycleEventIsOrgScopedSoRenamesStillRoute() throws Exception {
        // The payload carries the NEW name; a repo-tier subject built from it would match neither the
        // monitored-repo filter (pinned to the OLD name) nor the org filter, so the event — and every
        // later event for that repo — would be silently ACK-dropped.
        JsonNode payload = objectMapper.readTree(
                "{\"action\":\"renamed\",\"repository\":{\"name\":\"web-renamed\",\"owner\":{\"login\":\"acme\"}}}");
        String subject =
                deriver.read(payload, Map.of("X-GitHub-Event", "repository")).subject();

        assertThat(subject).isEqualTo("github.acme.?.repository");
    }

    @Test
    void repositoryLifecycleEventFallsBackToOrganizationLoginForOwner() throws Exception {
        JsonNode payload =
                objectMapper.readTree("{\"repository\":{\"name\":\"web\"},\"organization\":{\"login\":\"acme\"}}");
        String subject =
                deriver.read(payload, Map.of("X-GitHub-Event", "repository")).subject();

        assertThat(subject).isEqualTo("github.acme.?.repository");
    }

    @Test
    void nonLifecycleEventsKeepTheRepositoryTier() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");

        assertThat(deriver.read(payload, Map.of("X-GitHub-Event", "issues")).subject())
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
        var read = deriver.read(fixture(file), Map.of("X-GitHub-Event", event));

        assertThat(read.subject()).isEqualTo("github.?.?." + event);
        assertThat(read.whilePaused()).as("GitHub sends it once").isTrue();
        assertThat(read.onlyRemoves())
                .as("applies during the pause")
                .isEqualTo(file.startsWith("installation.deleted"));
    }

    @Test
    void admitsOnlyTheRenameActionForAnInstallationTarget() throws Exception {
        ObjectNode payload = (ObjectNode) fixture("installation_target.json");
        var headers = Map.of("X-GitHub-Event", "installation_target");
        payload.put("action", "ReNaMeD");
        assertThat(deriver.read(payload, headers).subject()).isEqualTo("github.?.?.installation_target");
        payload.put("action", "unknown_action");
        assertThatIllegalArgumentException().isThrownBy(() -> deriver.read(payload, headers));
        payload.remove("action");
        assertThatIllegalArgumentException().isThrownBy(() -> deriver.read(payload, headers));
    }

    @Test
    void shouldKeepAnInstallationEventInTheOneOrderWhenItsPayloadNamesTheOrganization() throws Exception {
        ObjectNode payload = (ObjectNode) fixture("installation_target.json");
        payload.putObject("organization").put("login", "acme");

        assertThat(deriver.read(payload, Map.of("X-GitHub-Event", "installation_target"))
                        .subject())
                .isEqualTo("github.?.?.installation_target");
    }

    @Test
    void shouldNameOnlyTheInstallationOfTheSignedPayload() throws Exception {
        var sent = work("{\"id\":17}");
        assertThat(sent.sender()).isEqualTo(new Installation("https://github.com", 42L, "17", new Work("acme", "a.b")));
        assertThat(sent.onlyRemoves()).isFalse();

        for (String installation : new String[] {
            "{\"id\":0}",
            "{\"id\":-1}",
            "{\"id\":1.5}",
            "{\"id\":\"17\"}",
            "{\"id\":null}",
            "{\"id\":99999999999999999999}",
            "{}",
            "null"
        }) {
            var unknown = work(installation);
            assertThat(unknown.sender()).as(installation).isNull();
            assertThat(unknown.about()).as(installation).isEmpty();
        }
    }

    private VerifiedEvent work(String installation) {
        return deriver.read(
                objectMapper.readTree(
                        "{\"repository\":{\"name\":\"a.b\",\"owner\":{\"login\":\"acme\"}},\"installation\":"
                                + installation + "}"),
                Map.of("X-GitHub-Event", "issues"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            issues                      | issues.deleted.json                      | issue:3578523639
            issue_comment               | issue_comment.deleted.json               | issue:3578496080,issue-comment:3476883532
            pull_request_review_comment | pull_request_review_comment.deleted.json | review-comment:2471121562
            repository                  | repository.deleted.json                  |
            """)
    void shouldMarkOnlyTheDeletionThatErasesAnItem(String event, String file, @Nullable String items) throws Exception {
        ObjectNode payload = (ObjectNode) fixture(file);

        var deletion = deriver.read(payload, Map.of("X-GitHub-Event", event));
        assertThat(deletion.onlyRemoves()).isTrue();
        // GitHub can restore a repository, so a deletion does not name it.
        if (items == null) assertThat(deletion.about()).isEmpty();
        else assertThat(deletion.about()).containsExactly(items.split(","));

        var edit = deriver.read(payload.put("action", "edited"), Map.of("X-GitHub-Event", event));
        assertThat(edit.onlyRemoves()).isFalse();
        assertThat(edit.about())
                .containsExactly(("repository:998279771" + (items == null ? "" : "," + items)).split(","));
    }

    @ParameterizedTest
    @CsvSource({"label,label.deleted.json", "milestone,milestone.deleted.json", "team,team.org.deleted.json"})
    void shouldLeaveOtherDeletionsInTheOrderOfTheirWork(String event, String file) throws Exception {
        assertThat(deriver.read(fixture(file), Map.of("X-GitHub-Event", event)).onlyRemoves())
                .isFalse();
    }

    /** Each of these events can store the words of every item that it names. */
    @Test
    void shouldNameEveryItemWhoseWordsTheEventHas() throws Exception {
        var relation = deriver.read(fixture("sub_issues.sub_issue_added.json"), Map.of("X-GitHub-Event", "sub_issues"));
        var thread = objectMapper.readTree(
                "{\"repository\":{\"id\":1},\"thread\":{\"comments\":[{\"id\":2},{\"id\":3},{\"id\":\"x\"}]}}");

        assertThat(relation.about()).containsExactly("repository:998279771", "issue:3578496597", "issue:3578496080");
        assertThat(deriver.read(thread, Map.of("X-GitHub-Event", "pull_request_review_thread"))
                        .about())
                .containsExactly("repository:1", "review-comment:2", "review-comment:3");
    }

    /** The deletion of a pinned comment must not end the deletion of its issue, or of another comment there. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            labeled | repository:1,issue-comment:3,issue:2
            deleted | issue:2
            """)
    void shouldNameThePinnedCommentOfAnIssueUnlessTheEventIsADeletion(String action, String items) {
        var payload = objectMapper.readTree("""
                {"action":"%s","repository":{"id":1},"issue":{"id":2,"pinned_comment":{"id":3,"body":"words"}}}
                """.formatted(action));

        assertThat(deriver.read(payload, Map.of("X-GitHub-Event", "issues")).about())
                .containsExactly(items.split(","));
    }

    @Test
    void shouldNameTheAccountForAnEventWithoutARepositoryOrAboutItsLifecycle() throws Exception {
        var account = new Installation("https://github.com", 42L, "17", new Work("acme", null));
        var member = objectMapper.readTree("{\"organization\":{\"login\":\"acme\"},\"installation\":{\"id\":17}}");
        var renamed = objectMapper.readTree(
                "{\"repository\":{\"name\":\"new\",\"owner\":{\"login\":\"acme\"}},\"installation\":{\"id\":17}}");

        assertThat(deriver.read(member, Map.of("X-GitHub-Event", "member")).sender())
                .isEqualTo(account);
        assertThat(deriver.read(renamed, Map.of("X-GitHub-Event", "repository")).sender())
                .isEqualTo(account);
    }

    @Test
    void shouldNameNoSenderForWorkWithoutAnAccount() throws Exception {
        var event = deriver.read(
                objectMapper.readTree("{\"installation\":{\"id\":17}}"), Map.of("X-GitHub-Event", "issues"));

        assertThat(event.subject()).isEqualTo("github.?.?.issues");
        assertThat(event.sender()).isNull();
    }

    @Test
    void shouldNameNoWorkForAnEventAboutTheInstallation() throws Exception {
        var event = deriver.read(fixture("installation.deleted.json"), Map.of("X-GitHub-Event", "installation"));

        assertThat(event.sender())
                .isInstanceOfSatisfying(
                        Installation.class,
                        installation -> assertThat(installation.work()).isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"issues.opened.json", "pull_request.opened.json", "push.json"})
    void refusesWorkPayloadsRetaggedWithAnUnsignedInstallationControlHeader(String file) throws Exception {
        JsonNode payload = fixture(file);
        for (String event : new String[] {"installation", "installation_repositories", "installation_target"}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> deriver.read(payload, Map.of("X-GitHub-Event", event))
                            .subject());
        }
    }

    @Test
    void shouldNotTreatACapitalizedInstallationHeaderOnWorkAsASystemControl() throws Exception {
        var event = deriver.read(fixture("issues.opened.json"), Map.of("X-GitHub-Event", "Installation"));

        assertThat(event.subject()).endsWith(".Installation");
        assertThat(event.sender())
                .isNotEqualTo(new Installation("https://github.com", 42L, "17", null))
                .satisfiesAnyOf(
                        sender -> assertThat(sender).isNull(),
                        sender -> assertThat(sender)
                                .isInstanceOfSatisfying(
                                        Installation.class,
                                        sent -> assertThat(sent.work()).isNotNull()));
    }

    private JsonNode fixture(String file) throws Exception {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/integrations/github/" + file))) {
            return objectMapper.readTree(input);
        }
    }

    @Test
    void sanitizesDotsInTokens() throws Exception {
        JsonNode payload =
                objectMapper.readTree("{\"repository\":{\"name\":\"my.repo\",\"owner\":{\"login\":\"team.x\"}}}");
        String subject = deriver.read(payload, Map.of("X-GitHub-Event", "push")).subject();

        assertThat(subject).isEqualTo("github.team~x.my~repo.push");
    }

    @Test
    void missingEventHeaderBecomesPlaceholder() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");
        String subject = deriver.read(payload, Map.of()).subject();

        assertThat(subject).isEqualTo("github.acme.web.?");
    }

    @Test
    void headerLookupIsCaseInsensitive() throws Exception {
        JsonNode payload = objectMapper.readTree("{\"repository\":{\"name\":\"web\",\"owner\":{\"login\":\"acme\"}}}");
        String subject = deriver.read(payload, Map.of("x-github-event", "ping")).subject();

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
}
