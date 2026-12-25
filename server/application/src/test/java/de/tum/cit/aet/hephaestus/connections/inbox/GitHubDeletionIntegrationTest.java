package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProof;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Deletions on GitHub, received as the webhook route does it and handled with the handlers of the application. The
 * recorded payloads name one account, one repository and two people. Each test gives them names and ids of its own.
 */
@ResourceLock(value = OwnInbox.GITHUB_WEBHOOKS, mode = ResourceAccessMode.READ)
class GitHubDeletionIntegrationTest extends BaseIntegrationTest {
    private static final String WORDS = "private words";
    private static final int ANOTHER_ISSUE = 4711;

    /** The own names of the recorded logins. */
    private final Map<String, String> logins = Map.of(
            "HephaestusTest", Unique.name("HephaestusTest"),
            "FelixTJDietrich", Unique.name("author"),
            "hephaestususer", Unique.name("reviewer"));

    /** The own ids of the recorded ones. */
    private final Map<Long, Long> ids = new HashMap<>();

    private final String login = Objects.requireNonNull(logins.get("HephaestusTest"));
    private final String repositoryName = login + "/TestRepository";
    private final long repositoryNativeId = own(998279771L);
    private final long installation = Unique.id();

    private enum Item {
        ISSUE("issues", "opened", "issues", "issue"),
        ISSUE_COMMENT("issue_comment", "created", "issue_comment", "comment"),
        REVIEW_COMMENT("pull_request_review_comment", "created", "pull_request_review_comment", "comment"),
        REPOSITORY("issues", "opened", "repository", "issue");

        private final String event;
        private final String created;
        private final String deletedBy;
        private final String node;

        Item(String event, String created, String deletedBy, String node) {
            this.event = event;
            this.created = created;
            this.deletedBy = deletedBy;
            this.node = node;
        }
    }

    private enum Pause {
        SUSPENDED,
        TOKEN_REFUSED
    }

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private GitHubSubjectKeyDeriver deriver;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private DeletedIssues deletedIssues;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    private long workspaceId;
    private long providerId;

    /** The server's inbox, with the events of this test alone. */
    private OwnInbox inbox;

    @BeforeEach
    void connect() {
        inbox = new OwnInbox(context);
        providerId = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        var organization = new Organization();
        organization.setNativeId(own(215361191L));
        organization.setLogin(login);
        organization.setName(login);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setAvatarUrl("https://example.invalid/avatar");
        organization.setHtmlUrl("https://example.invalid/org");
        organization.setProviderId(providerId);
        var repository = new Repository();
        repository.setNativeId(repositoryNativeId);
        repository.setName("TestRepository");
        repository.setNameWithOwner(repositoryName);
        repository.setHtmlUrl("https://github.com/" + repositoryName);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setProviderId(providerId);
        repository.setOrganization(organizations.save(organization));
        repositories.save(repository);
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, login)
                        .withSlug(Unique.name("github-deletion")),
                installation);
        workspaceId = Objects.requireNonNull(workspace.getId());
        inbox.ownWorkspace(workspaceId);
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(workspace, repositoryName, repositoryNativeId));
    }

    @AfterEach
    void closeInbox() {
        inbox.close();
    }

    static Stream<Arguments> itemsAndPauses() {
        return Stream.of(Item.values())
                .flatMap(item -> Stream.of(Pause.values()).map(pause -> Arguments.of(item, pause)));
    }

    @ParameterizedTest
    @MethodSource("itemsAndPauses")
    void shouldEraseWhatIsStoredAndWhatWaitsWhenTheWorkspaceCannotAskGitHub(Item item, Pause pause) throws IOException {
        receive(item.event, change(item, item.created, WORDS));
        handleAll();
        assertThat(storedWords()).isOne();
        String edited = receive(item.event, change(item, "edited", WORDS + ", edited"));
        var another = change(Item.ISSUE, "opened", "words of another issue");
        ((ObjectNode) another.path("issue")).put("id", own(ANOTHER_ISSUE)).put("number", ANOTHER_ISSUE);
        String other = receive("issues", another);
        pause(pause);

        String deleted = receive(item.deletedBy, deletion(item));
        handleAll();

        assertThat(state(deleted)).isEqualTo("DONE");
        assertThat(storedWords()).isZero();
        assertThat(state(edited)).isEqualTo("DONE");
        assertThat(jdbc.queryForObject(
                        "SELECT octet_length(payload) FROM provider_event WHERE delivery_key = ?",
                        Integer.class,
                        edited))
                .isZero();
        assertThat(state(other)).isEqualTo(item == Item.REPOSITORY ? "DONE" : "QUEUED");

        end(pause);
        handleAll();

        assertThat(storedWords()).isZero();
        assertThat(count(
                        "SELECT count(*) FROM issue WHERE provider_id = ? AND native_id = ?",
                        providerId,
                        own(ANOTHER_ISSUE)))
                .isEqualTo(item == Item.REPOSITORY ? 0 : 1);
    }

    /** The payload of a deletion still has the item, its issue and the people. */
    @ParameterizedTest
    @EnumSource(Item.class)
    void shouldStoreNothingOfTheDeletionOfAnUnknownItem(Item item) throws IOException {
        String deleted = receive(item.deletedBy, deletion(item));

        handleAll();

        assertThat(state(deleted)).isEqualTo("DONE");
        assertThat(stored("issue")).isZero();
        assertThat(stored("issue_comment")).isZero();
        assertThat(stored("pull_request_review_comment")).isZero();
        assertThat(stored("\"user\"")).isZero();
    }

    @Test
    void shouldEraseAnIssueThatAPullRequestCloses() throws IOException {
        receive("issues", change(Item.ISSUE, "opened", WORDS));
        var another = change(Item.ISSUE, "opened", "words of a pull request");
        ((ObjectNode) another.path("issue")).put("id", own(ANOTHER_ISSUE)).put("number", ANOTHER_ISSUE);
        receive("issues", another);
        handleAll();
        assertThat(jdbc.update("""
                        INSERT INTO pull_request_closing_issue (pull_request_id, issue_id)
                        SELECT closing.id, closed.id FROM issue closing, issue closed
                        WHERE closing.repository_id = ? AND closing.number = ?
                          AND closed.repository_id = closing.repository_id AND closed.number <> closing.number
                        """, repository().getId(), ANOTHER_ISSUE)).isOne();

        String deleted = receive("issues", deletion(Item.ISSUE));
        handleAll();

        assertThat(state(deleted)).isEqualTo("DONE");
        assertThat(storedWords()).isZero();
        assertThat(stored("issue")).isOne();
    }

    /** GitHub sends the event of an installation once. It also counts for a workspace that is connected with a token. */
    @Test
    void shouldEraseADeletedRepositoryInAWorkspaceThatIsConnectedWithAToken() throws IOException {
        addWorkspaceWithAToken();
        receive("issues", change(Item.ISSUE, "opened", WORDS), 2);
        handleAll();
        assertThat(storedWords()).isOne();

        receive("repository", deletion(Item.REPOSITORY), 2);
        handleAll();

        assertThat(count("""
                        SELECT count(*) FROM repository_to_monitor m JOIN workspace w ON w.id = m.workspace_id
                        WHERE w.account_login = ?
                        """, login)).isZero();
        assertThat(storedWords()).isZero();
        assertThat(liveItems()).isZero();
    }

    /** GitHub can take a repository from the installation before it says that the repository was deleted. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @ResourceLock(OwnInbox.INSTALLATION_EVENTS)
    void shouldEraseTheEvidenceOfADeletedRepositoryThatTheWorkspaceStoppedBefore(boolean mirrorStays)
            throws IOException {
        int reached = stopWithEvidence(mirrorStays);

        receive("repository", deletion(Item.REPOSITORY), reached);
        handleAll();

        assertThat(evidenceWithWords()).isZero();
        assertThat(count("SELECT count(*) FROM item WHERE removed_at IS NULL AND workspace_id = " + workspaceId))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @ResourceLock(OwnInbox.INSTALLATION_EVENTS)
    void shouldKeepTheEvidenceOfAStoppedRepositoryUntilGitHubDeletesExactlyThisOne(boolean mirrorStays)
            throws IOException {
        int reached = stopWithEvidence(mirrorStays);
        assertThat(evidenceWithWords()).isOne();
        // The stopped repository keeps its ID for good, so no other repository can take its place.
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE item SET source_native_id = 4711 WHERE workspace_id = ? AND kind = 'scm.repository'",
                        workspaceId))
                .hasMessageContaining("item identity is immutable");

        var renamed = fixture("repository", "renamed");
        ((ObjectNode) renamed.path("repository")).put("id", repositoryNativeId);
        // A new repository can take the old name.
        var anotherWithTheName = deletion(Item.REPOSITORY);
        ((ObjectNode) anotherWithTheName.path("repository")).put("id", Unique.id());
        for (var event : List.of(fixture("repository", "transferred"), renamed, anotherWithTheName)) {
            String delivery = receive("repository", event, reached);
            handleAll();
            assertThat(count("SELECT count(*) FROM provider_event WHERE state = 'DONE' AND delivery_key = '" + delivery
                            + "'"))
                    .isEqualTo(reached);
            assertThat(evidenceWithWords()).isOne();
        }
    }

    /**
     * Stores words in the evidence of an issue, and then takes the repository from the installation.
     *
     * @param mirrorStays whether another workspace still monitors the repository, so that its mirror stays
     * @return the number of workspaces that an event of the repository reaches
     */
    private int stopWithEvidence(boolean mirrorStays) throws IOException {
        if (mirrorStays) addWorkspaceWithAToken();
        int reached = mirrorStays ? 2 : 1;
        receive("issues", change(Item.ISSUE, "opened", "an issue"), reached);
        handleAll();
        assertThat(jdbc.update("""
                INSERT INTO item_event (id, workspace_id, item_id, name, item_version, occurred_at, found_by, decided_at,
                    evidence, evidence_expires_at)
                SELECT gen_random_uuid(), workspace_id, id, 'scm.issue.updated', 'v1', now(), 'WEBHOOK', now(),
                    jsonb_build_object('body', CAST(? AS text)), now() + interval '30 days'
                FROM item WHERE workspace_id = ? AND kind = 'scm.issue'
                """, WORDS, workspaceId)).isOne();
        OwnInbox.forgetInstallationEvents(jdbc);
        inbox.ownDelivery(receive("installation_repositories", fixture("installation_repositories", "removed")));
        handleAll();
        assertThat(count("SELECT count(*) FROM repository_to_monitor WHERE workspace_id = " + workspaceId))
                .isZero();
        assertThat(repositories
                        .findByNativeIdAndProviderId(repositoryNativeId, providerId)
                        .isPresent())
                .isEqualTo(mirrorStays);
        return reached;
    }

    /** GitHub restores a deleted repository with its ID. The sync can then store it again before the second deletion. */
    @Test
    void shouldKeepTheSecondDeletionOfARestoredRepository() throws IOException {
        String first = receive("repository", deletion(Item.REPOSITORY));
        receive("issues", change(Item.ISSUE, "opened", WORDS));
        String deletedIssue = receive("issues", deletion(Item.ISSUE));
        String second = receive("repository", deletion(Item.REPOSITORY));

        for (int handled = 0; !state(first).equals("DONE"); handled++) {
            assertThat(handled).isLessThan(4);
            assertThat(state(second)).isEqualTo("QUEUED");
            assertThat(inbox.consumer().claimAndHandle()).isTrue();
        }

        assertThat(state(second)).isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject(
                        "SELECT octet_length(payload) FROM provider_event WHERE delivery_key = ?",
                        Integer.class,
                        deletedIssue))
                .isPositive();
        handleAll();
        assertThat(state(second)).isEqualTo("DONE");
    }

    /** The sweep finds the deletions whose event never arrived. */
    @Test
    void shouldEraseAMissingIssueOnceGitHubSaysThatItWasDeleted() throws IOException {
        int number = receiveACommentedIssue();
        long repositoryId = repository().getId();

        // First GitHub does not say it, so the issue only gets a mark and keeps its words.
        var unproven = deletedIssues.findIssues(repositoryId, Set.of(), tool(false), () -> false);
        assertThat(unproven.issues()).isEmpty();
        mark(number);
        assertThat(storedWords()).isEqualTo(2);
        String type = Unique.name("IT");
        jdbc.update("""
                INSERT INTO issue_type (native_id, name, color, is_enabled, organization_id, last_sync_at)
                SELECT ?, 'Task', 'BLUE', true, organization_id, now() FROM repository WHERE id = ?
                """, type, repositoryId);
        jdbc.update(
                "UPDATE issue SET issue_type_id = (SELECT id FROM issue_type WHERE native_id = ?) WHERE repository_id = ?",
                type,
                repositoryId);

        var found = deletedIssues.findIssues(repositoryId, Set.of(), tool(true), () -> false);
        transactions.executeWithoutResult(status -> deletedIssues.erase(
                workspaceId, repository(), IdentityProviderType.GITHUB, DeletedItemKind.ISSUE, found));

        assertThat(found.numbers()).containsExactly(number);
        var sent = change(Item.ISSUE_COMMENT, "created", WORDS).path("issue");
        assertThat(found.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.nativeId()).isEqualTo(sent.path("id").asLong());
            assertThat(issue.authorNativeId())
                    .isEqualTo(sent.path("user").path("id").asLong());
            assertThat(issue.type()).isEqualTo("Task");
        });
        assertThat(storedWords()).isZero();
        assertThat(stored("issue")).isZero();
        assertThat(stored("issue_comment")).isZero();
        assertThat(liveItems()).isZero();

        // An event of the time before the deletion can arrive after it.
        var late = change(Item.ISSUE, "edited", WORDS);
        ((ObjectNode) late.path("issue")).put("id", sent.path("id").asLong()).put("number", number);
        receive("issues", late);
        var lateComment = change(Item.ISSUE_COMMENT, "created", WORDS);
        ((ObjectNode) lateComment.path("comment")).put("id", 4712L);
        receive("issue_comment", lateComment);
        handleAll();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue WHERE repository_id = ?", Long.class, repositoryId))
                .isZero();
        assertThat(count("SELECT count(*) FROM issue_comment WHERE native_id = 4712"))
                .isZero();
        assertThat(liveItems()).isZero();
    }

    @Test
    void shouldFindAMissingIssueWithoutAnAuthorOrAType() throws IOException {
        int number = receiveACommentedIssue();
        jdbc.update(
                "UPDATE issue SET author_id = NULL, issue_type_id = NULL WHERE repository_id = ?",
                repository().getId());

        assertThat(deletedIssues
                        .findIssues(repository().getId(), Set.of(), tool(true), () -> false)
                        .numbers())
                .containsExactly(number);
    }

    private int receiveACommentedIssue() throws IOException {
        var commented = change(Item.ISSUE_COMMENT, "created", WORDS);
        var issue = (ObjectNode) commented.path("issue");
        issue.put("body", WORDS);
        receive("issue_comment", commented);
        handleAll();
        assertThat(storedWords()).isEqualTo(2);
        assertThat(liveItems()).isOne();
        return issue.path("number").asInt();
    }

    private void mark(int number) {
        int marked = Objects.requireNonNull(transactions.execute(status ->
                issues.tombstoneIssuesByRepositoryIdAndNumbers(repository().getId(), List.of(number), Instant.now())));
        assertThat(marked).isOne();
    }

    private Repository repository() {
        return repositories
                .findByNativeIdAndProviderId(repositoryNativeId, providerId)
                .orElseThrow();
    }

    private static IssueProof tool(boolean saysDeleted) {
        return new IssueProof() {
            @Override
            public boolean showsRepository() {
                return true;
            }

            @Override
            public boolean isGone(StoredIssue issue) {
                return saysDeleted;
            }
        };
    }

    private void pause(Pause pause) {
        switch (pause) {
            case SUSPENDED -> jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspaceId);
            case TOKEN_REFUSED -> {
                problems.report(connectionId(), workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, false);
                jdbc.update(
                        "UPDATE provider_event SET credential_wait_started_at = now()"
                                + " WHERE state = 'QUEUED' AND workspace_id = ?",
                        workspaceId);
            }
        }
    }

    private void end(Pause pause) {
        switch (pause) {
            case SUSPENDED -> jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspaceId);
            case TOKEN_REFUSED ->
                problems.report(connectionId(), workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, true);
        }
    }

    private long connectionId() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM connection WHERE workspace_id = ?", Long.class, workspaceId));
    }

    /** The payload of a deletion is the item as it was. So it is also the payload of an earlier event of the item. */
    private ObjectNode change(Item item, String action, String words) throws IOException {
        var payload = fixture(item.event);
        payload.put("action", action);
        ((ObjectNode) payload.path(item.node)).put("body", words);
        return payload;
    }

    private ObjectNode deletion(Item item) throws IOException {
        return fixture(item.deletedBy);
    }

    private ObjectNode fixture(String event) throws IOException {
        return fixture(event, "deleted");
    }

    private ObjectNode fixture(String event, String action) throws IOException {
        String recorded = new ClassPathResource("github/" + event + "." + action + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
        for (var name : logins.entrySet()) recorded = recorded.replace(name.getKey(), name.getValue());
        var payload = (ObjectNode) mapper.readTree(recorded);
        giveOwnIds(payload);
        // The event of an installation names more than its ID.
        var installationNode =
                payload.path("installation") instanceof ObjectNode named ? named : payload.putObject("installation");
        installationNode.put("id", installation);
        return payload;
    }

    private void giveOwnIds(JsonNode node) {
        if (node instanceof ObjectNode object)
            for (String key : List.of("id", "pull_request_review_id"))
                if (object.path(key).isIntegralNumber())
                    object.put(key, own(object.path(key).asLong()));
        node.forEach(this::giveOwnIds);
    }

    private long own(long recorded) {
        return ids.computeIfAbsent(recorded, _ -> Unique.id());
    }

    private void addWorkspaceWithAToken() {
        var second = workspaces.save(WorkspaceTestFixtures.installationWorkspace(installation, login)
                .withSlug(Unique.name("github-deletion-token"))
                .build());
        var connection = new Connection(
                Objects.requireNonNull(second.getId()), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setDisplayName(login);
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.save(connection);
        inbox.ownWorkspace(second.getId());
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(second, repositoryName, repositoryNativeId));
    }

    /** @return the delivery key of the stored event */
    private String receive(String event, ObjectNode payload) {
        return receive(event, payload, 1);
    }

    private String receive(String event, ObjectNode payload, int workspacesReached) {
        String delivery = UUID.randomUUID().toString();
        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        deriver.read(payload, Map.of("X-GitHub-Event", event)),
                        delivery,
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo(new Stored(workspacesReached));
        return delivery;
    }

    private void handleAll() {
        for (int handled = 0; inbox.consumer().claimAndHandle(); handled++)
            assertThat(handled).isLessThan(20);
    }

    private String state(String delivery) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery));
    }

    private long storedWords() {
        return count("""
                SELECT count(*) FROM (
                    SELECT provider_id, native_id, title || ' ' || COALESCE(body, '') AS words FROM issue
                    UNION ALL SELECT provider_id, native_id, body FROM issue_comment
                    UNION ALL SELECT provider_id, native_id, body FROM pull_request_review_comment) stored
                WHERE words LIKE '%private words%' AND provider_id = ? AND native_id = ANY(?)
                """, providerId, ids.values().toArray(Long[]::new));
    }

    /** How many rows of the payloads of this test are in the table. */
    private long stored(String table) {
        return count(
                "SELECT count(*) FROM " + table + " WHERE provider_id = ? AND native_id = ANY(?)",
                providerId,
                ids.values().toArray(Long[]::new));
    }

    private long evidenceWithWords() {
        return count("""
                SELECT count(*) FROM item_event e JOIN workspace w ON w.id = e.workspace_id
                WHERE e.evidence::text LIKE '%private words%' AND w.account_login = ?
                """, login);
    }

    private long liveItems() {
        return count("""
                SELECT count(*) FROM item i JOIN workspace w ON w.id = i.workspace_id
                WHERE w.account_login = ? AND i.kind = 'scm.issue' AND i.removed_at IS NULL
                """, login);
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
