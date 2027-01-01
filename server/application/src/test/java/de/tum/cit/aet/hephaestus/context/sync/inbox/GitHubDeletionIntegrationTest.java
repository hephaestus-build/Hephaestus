package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueProof;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Deletions on GitHub, received as the webhook route does it and handled with the handlers of the application. */
class GitHubDeletionIntegrationTest extends BaseIntegrationTest {
    private static final String LOGIN = "HephaestusTest";
    private static final String REPOSITORY = LOGIN + "/TestRepository";
    private static final long REPOSITORY_NATIVE_ID = 998279771L;
    private static final long INSTALLATION_ID = 10001L;
    private static final String WORDS = "private words";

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
    private ProviderEventConsumer consumer;

    @Autowired
    private OrganizationJobs jobs;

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
    private ConnectedRepositoryRepository monitors;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long workspaceId;
    private long serverId;

    @BeforeEach
    void connect() {
        databaseTestUtils.cleanDatabase();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        serverId = Objects.requireNonNull(provider.getId());
        var organization = new Organization();
        organization.setNativeId(215361191L);
        organization.setLogin(LOGIN);
        organization.setName(LOGIN);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setAvatarUrl("https://example.invalid/avatar");
        organization.setHtmlUrl("https://example.invalid/org");
        organization.setServerId(serverId);
        var repository = new Repository();
        repository.setNativeId(REPOSITORY_NATIVE_ID);
        repository.setName("TestRepository");
        repository.setNameWithOwner(REPOSITORY);
        repository.setHtmlUrl("https://github.com/" + REPOSITORY);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setServerId(serverId);
        repository.setOrganization(organizations.save(organization));
        repositories.save(repository);
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(INSTALLATION_ID, LOGIN)
                        .withSlug("github-deletion"),
                INSTALLATION_ID);
        workspaceId = Objects.requireNonNull(workspace.getId());
        WorkFixtures.registerServer(workspaceId, WorkspaceTestFixtures.sourceId(workspaceId));
        monitors.save(connectedRepository(workspace, REPOSITORY, REPOSITORY_NATIVE_ID));
    }

    static Stream<Arguments> itemsAndPauses() {
        return Stream.of(Item.values())
                .flatMap(item -> Stream.of(Pause.values()).map(pause -> Arguments.of(item, pause)));
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @MethodSource("itemsAndPauses")
    void shouldEraseWhatIsStoredAndWhatWaitsWhenTheWorkspaceCannotAskGitHub(Item item, Pause pause) throws IOException {
        receive(item.event, change(item, item.created, WORDS));
        handleAll();
        assertThat(storedWords()).isOne();
        String edited = receive(item.event, change(item, "edited", WORDS + ", edited"));
        var another = change(Item.ISSUE, "opened", "words of another issue");
        ((ObjectNode) another.path("issue")).put("id", 4711L).put("number", 4711);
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
        assertThat(count("SELECT count(*) FROM github.issue WHERE number = 4711"))
                .isEqualTo(item == Item.REPOSITORY ? 0 : 1);
    }

    /** The payload of a deletion still has the item, its issue and the people. */
    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(Item.class)
    void shouldStoreNothingOfTheDeletionOfAnUnknownItem(Item item) throws IOException {
        String deleted = receive(item.deletedBy, deletion(item));

        handleAll();

        assertThat(state(deleted)).isEqualTo("DONE");
        assertThat(count("SELECT (SELECT count(*) FROM github.issue) + (SELECT count(*) FROM github.pull_request)"))
                .isZero();
        assertThat(count("SELECT count(*) FROM github.comment")).isZero();
        assertThat(count("SELECT count(*) FROM github.review_comment")).isZero();
        assertThat(count("SELECT count(*) FROM provider_user")).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldEraseAnIssueThatAPullRequestCloses() throws IOException {
        receive("issues", change(Item.ISSUE, "opened", WORDS));
        handleAll();
        assertThat(jdbc.update("""
                        INSERT INTO github.pull_request (server_id, repository_id, native_id, number, title, body, state,
                            comments_count, merged, draft, additions, deletions, changed_files, commits, created_at, updated_at)
                        SELECT server_id, repository_id, 4711, 4711, 'Closing work', 'words of a pull request', 'OPEN',
                            0, false, false, 0, 0, 0, 0, now(), now()
                        FROM github.issue WHERE repository_id = ?
                        """, repository().getId())).isOne();
        StoredWorkFixtures.closes(
                workspaceId,
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM github.pull_request WHERE repository_id=? AND number=4711",
                        Long.class,
                        repository().getId())),
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM github.issue WHERE repository_id=?",
                        Long.class,
                        repository().getId())));

        String deleted = receive("issues", deletion(Item.ISSUE));
        handleAll();

        assertThat(state(deleted)).isEqualTo("DONE");
        assertThat(storedWords()).isZero();
        assertThat(count("SELECT (SELECT count(*) FROM github.issue) + (SELECT count(*) FROM github.pull_request)"))
                .isOne();
    }

    /** GitHub sends the event of an installation once. It also counts for a workspace that is connected with a token. */
    @UnboundEntryPoint
    @Test
    void shouldEraseADeletedRepositoryInAWorkspaceThatIsConnectedWithAToken() throws IOException {
        addWorkspaceWithAToken();
        receive("issues", change(Item.ISSUE, "opened", WORDS), 2);
        handleAll();
        assertThat(storedWords()).isOne();

        receive("repository", deletion(Item.REPOSITORY), 2);
        handleAll();

        assertThat(count("SELECT count(*) FROM github.connected_repository")).isZero();
        assertThat(storedWords()).isZero();
        assertThat(liveItems()).isZero();
    }

    /** GitHub can take a repository from the installation before it says that the repository was deleted. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEraseTheEvidenceOfADeletedRepositoryThatTheWorkspaceStoppedBefore(boolean mirrorStays)
            throws IOException {
        int reached = stopWithEvidence(mirrorStays);

        receive("repository", deletion(Item.REPOSITORY), reached);
        handleAll();

        assertThat(evidenceWithWords()).isZero();
        assertThat(count("SELECT count(*) FROM item WHERE removed_at IS NULL AND workspace_id = " + workspaceId))
                .isZero();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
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
        ((ObjectNode) renamed.path("repository")).put("id", REPOSITORY_NATIVE_ID);
        // A new repository can take the old name.
        var anotherWithTheName = deletion(Item.REPOSITORY);
        ((ObjectNode) anotherWithTheName.path("repository")).put("id", 4711L);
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
                INSERT INTO item_event (id, workspace_id, item_id, name, item_version, occurred_at, found_by,
                    evidence)
                SELECT gen_random_uuid(), workspace_id, id, 'scm.issue.updated', 'v1', now(), 'WEBHOOK',
                    jsonb_build_object('body', CAST(? AS text))
                FROM item WHERE workspace_id = ? AND kind = 'scm.issue'
                """, WORDS, workspaceId)).isOne();
        receive("installation_repositories", fixture("installation_repositories", "removed"));
        handleAll();
        assertThat(count("SELECT count(*) FROM github.connected_repository WHERE workspace_id = " + workspaceId))
                .isZero();
        assertThat(fixtureSql
                        .asCaller(repositories)
                        .findByNativeIdAndServerId(REPOSITORY_NATIVE_ID, serverId)
                        .isPresent())
                .isEqualTo(mirrorStays);
        return reached;
    }

    /** GitHub restores a deleted repository with its ID. The sync can then store it again before the second deletion. */
    @UnboundEntryPoint
    @Test
    void shouldKeepTheSecondDeletionOfARestoredRepository() throws IOException {
        String first = receive("repository", deletion(Item.REPOSITORY));
        receive("issues", change(Item.ISSUE, "opened", WORDS));
        String deletedIssue = receive("issues", deletion(Item.ISSUE));
        String second = receive("repository", deletion(Item.REPOSITORY));

        for (int handled = 0; !state(first).equals("DONE"); handled++) {
            assertThat(handled).isLessThan(4);
            assertThat(state(second)).isEqualTo("QUEUED");
            assertThat(StoredEventHandling.claimOne(consumer, jobs)).isTrue();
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
    @UnboundEntryPoint
    @Test
    void shouldEraseAMissingIssueOnceGitHubSaysThatItWasDeleted() throws IOException {
        int number = receiveACommentedIssue();
        long repositoryId = repository().getId();

        // First GitHub does not say it, so the issue only gets a mark and keeps its words.
        var unproven = fixtureSql.asCaller(deletedIssues).findIssues(repositoryId, Set.of(), tool(false), () -> false);
        assertThat(unproven.issues()).isEmpty();
        mark(number);
        assertThat(storedWords()).isEqualTo(2);
        jdbc.update("""
                INSERT INTO github.issue_type (native_id, name, color, is_enabled, organization_id, last_sync_at)
                SELECT 'IT_1', 'Task', 'BLUE', true, id, now() FROM github.organization
                """);
        jdbc.update(
                "UPDATE github.issue SET issue_type_id = (SELECT id FROM github.issue_type WHERE native_id = 'IT_1')");

        var found = fixtureSql.asCaller(deletedIssues).findIssues(repositoryId, Set.of(), tool(true), () -> false);
        fixtureSql
                .asCaller(transactions)
                .executeWithoutResult(status -> deletedIssues.erase(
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
        assertThat(count("SELECT count(*) FROM github.issue")).isZero();
        assertThat(count("SELECT count(*) FROM github.comment")).isZero();
        assertThat(liveItems()).isZero();

        // An event of the time before the deletion can arrive after it.
        var late = change(Item.ISSUE, "edited", WORDS);
        ((ObjectNode) late.path("issue")).put("id", sent.path("id").asLong()).put("number", number);
        receive("issues", late);
        var lateComment = change(Item.ISSUE_COMMENT, "created", WORDS);
        ((ObjectNode) lateComment.path("comment")).put("id", 4712L);
        receive("issue_comment", lateComment);
        handleAll();

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.issue WHERE repository_id = ?", Long.class, repositoryId))
                .isZero();
        assertThat(count("SELECT count(*) FROM github.comment WHERE native_id = 4712"))
                .isZero();
        assertThat(liveItems()).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldFindAMissingIssueWithoutAnAuthorOrAType() throws IOException {
        int number = receiveACommentedIssue();
        jdbc.update("UPDATE github.issue SET author_id = NULL, issue_type_id = NULL");

        assertThat(fixtureSql
                        .asCaller(deletedIssues)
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
        int marked = Objects.requireNonNull(fixtureSql
                .asCaller(transactions)
                .execute(status -> issues.tombstoneIssuesByRepositoryIdAndNumbers(
                        repository().getId(), List.of(number), Instant.now())));
        assertThat(marked).isOne();
    }

    private Repository repository() {
        return fixtureSql
                .asCaller(repositories)
                .findByNativeIdAndServerId(REPOSITORY_NATIVE_ID, serverId)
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
                fixtureSql
                        .asCaller(problems)
                        .report(connectionId(), workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, false);
                jdbc.update("UPDATE provider_event SET credential_wait_started_at = now() WHERE state = 'QUEUED'");
            }
        }
    }

    private void end(Pause pause) {
        switch (pause) {
            case SUSPENDED -> jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspaceId);
            case TOKEN_REFUSED ->
                fixtureSql
                        .asCaller(problems)
                        .report(connectionId(), workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, true);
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
        var payload = (ObjectNode) mapper.readTree(
                new ClassPathResource("integrations/github/" + event + "." + action + ".json").getContentAsByteArray());
        // The event of an installation names more than its ID.
        var installation =
                payload.path("installation") instanceof ObjectNode named ? named : payload.putObject("installation");
        installation.put("id", INSTALLATION_ID);
        return payload;
    }

    private void addWorkspaceWithAToken() {
        var second = fixtureSql
                .asCaller(workspaces)
                .save(WorkspaceTestFixtures.installationWorkspace(INSTALLATION_ID, LOGIN)
                        .withSlug("github-deletion-token")
                        .build());
        var connection = new Connection(
                Objects.requireNonNull(second.getId()), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setDisplayName(LOGIN);
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        fixtureSql.asCaller(connections).save(connection);
        fixtureSql
                .first()
                .bind()
                .run(() -> WorkFixtures.registerServer(connection.getWorkspaceId(), connection.getId()));
        fixtureSql.asCaller(monitors).save(connectedRepository(second, REPOSITORY, REPOSITORY_NATIVE_ID));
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
        for (int handled = 0; StoredEventHandling.claimOne(consumer, jobs); handled++)
            assertThat(handled).isLessThan(20);
    }

    private String state(String delivery) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery));
    }

    private long storedWords() {
        return count("""
                SELECT count(*) FROM (
                    SELECT title || ' ' || COALESCE(body, '') AS words FROM github.issue
                    UNION ALL SELECT title || ' ' || COALESCE(body, '') FROM github.pull_request
                    UNION ALL SELECT body FROM github.comment
                    UNION ALL SELECT body FROM github.review_comment) stored
                WHERE words LIKE '%private words%'
                """);
    }

    private long evidenceWithWords() {
        return count("SELECT count(*) FROM item_event WHERE evidence::text LIKE '%private words%'");
    }

    private long liveItems() {
        return count("SELECT count(*) FROM item WHERE kind = 'scm.issue' AND removed_at IS NULL");
    }

    private long count(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
