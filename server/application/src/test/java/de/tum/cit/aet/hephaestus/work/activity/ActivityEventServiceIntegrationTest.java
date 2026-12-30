package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.work.activity.adapter.ActivityPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ActivityEventServiceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ActivityEventService activityEventService;

    @Autowired
    private ActivityEventRepository activityEventRepository;

    @Autowired
    private ActivityPersonDataCatalog activityPersonData;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private JdbcTemplate jdbc;

    /** A fixture changes the schema as its owner: the application role cannot. */
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private ActivityLedgerReconciler reconciler;

    @Autowired
    private ConnectionRepository connections;

    private Workspace testWorkspace;
    private IdentityProvider gitProvider;
    private User testUser;
    private Repository testRepository;
    private Connection connection;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
    }

    private void setupTestData() {
        // Create workspace
        testWorkspace = new Workspace();
        testWorkspace.setWorkspaceSlug("test-workspace");
        testWorkspace.setDisplayName("Test Workspace");
        testWorkspace.setAccountLogin("test-org");
        testWorkspace.setAccountType(AccountType.ORG);
        testWorkspace = workspaceRepository.save(testWorkspace);

        // Create git provider
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create user
        testUser = new User();
        testUser.setNativeId(12345L);
        testUser.setLogin("test-user");
        testUser.setName("Test User");
        testUser.setAvatarUrl("https://example.com/avatar.png");
        testUser.setHtmlUrl("https://github.com/test-user");
        testUser.setType(User.Type.USER);
        testUser.setCreatedAt(Instant.now());
        testUser.setUpdatedAt(Instant.now());
        testUser.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testUser = userRepository.save(testUser);

        testRepository = repositoryRepository.save(repository(67890L, "test-org/test-repo"));
        connection = new Connection(testWorkspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        jdbc.update(
                "INSERT INTO"
                        + " repository_to_monitor(workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)"
                        + " VALUES (?,?,?,?,?,'[]')",
                testWorkspace.getId(),
                connection.getId(),
                testRepository.getProviderId(),
                testRepository.getNameWithOwner(),
                testRepository.getNativeId());
    }

    private Repository repository(long nativeId, String nameWithOwner) {
        var repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl("https://github.com/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        return repository;
    }

    private long issue(String type, long nativeId, int number, User author) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
            INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,author_id,created_at,state,
                comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
            VALUES (?,?,?,?,?,?,now(),'OPEN',0,false,false,'Work',false,0,0,0,0) RETURNING id
            """, Long.class, type, nativeId, gitProvider.getId(), testRepository.getId(), number, author.getId()));
    }

    private long review(long pull, long nativeId, User author) {
        return Objects.requireNonNull(
                jdbc.queryForObject("""
            INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,author_id,submitted_at,state,
                is_dismissed,body)
            VALUES (?,?,?,?,now(),'COMMENTED',false,'') RETURNING id
            """, Long.class, nativeId, gitProvider.getId(), pull, author.getId()));
    }

    /** Records an act in a transaction of its own, as the listener does in the transaction of the change. */
    private boolean record(
            Long workspaceId,
            ActivityEventType type,
            Instant occurredAt,
            @Nullable Long actorId,
            @Nullable Long repositoryId,
            ActivityTargetType targetType,
            Long targetId) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager)
                .execute(ignored -> activityEventService.record(
                        workspaceId, type, occurredAt, actorId, repositoryId, targetType, targetId)));
    }

    @Test
    void shouldKeepASelectedCommentEventThatNowNamesAnotherPerson() {
        var otherAuthor = new User();
        otherAuthor.setNativeId(12346L);
        otherAuthor.setLogin("other-author");
        otherAuthor.setAvatarUrl("");
        otherAuthor.setHtmlUrl("");
        otherAuthor.setType(User.Type.USER);
        otherAuthor.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        long otherId = Objects.requireNonNull(userRepository.save(otherAuthor).getId());
        long actorId = Objects.requireNonNull(testUser.getId());
        for (long target : List.of(71L, 72L)) {
            assertThat(record(
                            testWorkspace.getId(),
                            ActivityEventType.COMMENT_CREATED,
                            Instant.parse("2026-01-10T01:00:00Z"),
                            actorId,
                            testRepository.getId(),
                            ActivityTargetType.ISSUE_COMMENT,
                            target))
                    .isTrue();
        }

        var store = activityPersonData.contributors().stream()
                .filter(contributor -> contributor.store().equals("activity_event"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(null, List.of(), List.of(actorId));
        var selection = store.select(scope);
        jdbc.update("UPDATE activity_event SET actor_id=? WHERE target_id=71", otherId);
        jdbc.update("UPDATE activity_event SET actor_id=NULL WHERE target_id=72");

        assertThat(store.erase(selection, scope)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT actor_id FROM activity_event WHERE target_id IN (71,72)", Long.class))
                .containsExactly(otherId);
    }

    /** The act and the change it is about are one transaction: both are stored, or neither is. */
    @Nested
    class WithItsChange {
        private static final String FAILURE_CONSTRAINT = "test_activity_record_failure";

        /** Each kind that Activity shows, with its moment, its actor and what it is about. */
        private static final String ACTS = """
            PULL_REQUEST_OPENED created author pull_request
            PULL_REQUEST_MERGED merged author pull_request
            PULL_REQUEST_CLOSED closed author pull_request
            REVIEW_APPROVED submitted reviewer review
            REVIEW_CHANGES_REQUESTED submitted reviewer review
            REVIEW_COMMENTED submitted reviewer review
            COMMENT_CREATED created reviewer issue_comment
            REVIEW_COMMENT_CREATED created reviewer review_comment
            ISSUE_CREATED created author issue
            ISSUE_CLOSED closed author issue
            """;

        private User reviewer;
        private EveryActivityEvent events;

        @BeforeEach
        void work() {
            reviewer = new User();
            reviewer.setNativeId(12346L);
            reviewer.setLogin("reviewer");
            reviewer.setAvatarUrl("https://example.com/avatar.png");
            reviewer.setHtmlUrl("https://github.com/reviewer");
            reviewer.setType(User.Type.USER);
            reviewer.setProviderId(Objects.requireNonNull(gitProvider.getId()));
            reviewer = userRepository.save(reviewer);
            var pull = pullRequest();
            long thread = Objects.requireNonNull(
                    jdbc.queryForObject("""
                    INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,state,resolved_by_id)
                    VALUES (95003,?,?,'RESOLVED',?) RETURNING id
                    """, Long.class, gitProvider.getId(), pull.getId(), reviewer.getId()));
            events = new EveryActivityEvent(
                    testWorkspace.getId(),
                    Objects.requireNonNull(RepositoryRef.from(testRepository)),
                    testUser.getId(),
                    reviewer.getId(),
                    pull.getId(),
                    issue("ISSUE", 95002L, 32, testUser),
                    review(pull.getId(), 95004L, reviewer),
                    95005L,
                    95006L,
                    thread,
                    95007L);
        }

        /** The events of the other kinds arrive too, and their changes are stored without an act. */
        @Test
        void shouldStoreOnlyTheKindsThatActivityShowsAndEachOnceHoweverOftenTheEventArrives() {
            for (var type : ActivityEventType.values()) {
                change(type);
                change(type);

                assertThat(titleOfTheWork()).isEqualTo(type.name());
            }

            assertThat(acts()).containsExactlyInAnyOrderElementsOf(expectedActs());
        }

        @Test
        void shouldKeepNeitherTheChangeNorTheActWhenAnActCannotBeWrittenAndStoreBothWhenTheEventComesAgain() {
            schemaOwner.execute("ALTER TABLE activity_event ADD CONSTRAINT " + FAILURE_CONSTRAINT
                    + " CHECK (workspace_id <> " + testWorkspace.getId() + ")");
            try {
                for (var type : shownKinds()) {
                    assertThatThrownBy(() -> change(type))
                            .as(type.name())
                            .isInstanceOf(DataIntegrityViolationException.class);
                }
                assertThat(titleOfTheWork()).isEqualTo("Before");
                assertThat(acts()).isEmpty();
            } finally {
                schemaOwner.execute("ALTER TABLE activity_event DROP CONSTRAINT " + FAILURE_CONSTRAINT);
            }

            change(ActivityEventType.PULL_REQUEST_MERGED);

            assertThat(titleOfTheWork()).isEqualTo("PULL_REQUEST_MERGED");
            assertThat(acts()).singleElement().asString().startsWith("PULL_REQUEST_MERGED ");
        }

        @Test
        void shouldKeepTheChangeWithoutAnActWhenTheWorkspaceDoesNotFollowTheRepository() {
            jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id=?", testWorkspace.getId());

            assertChangeWithoutAct(ActivityEventType.PULL_REQUEST_OPENED);
        }

        @Test
        void shouldKeepTheChangeWithoutAnActWhenTheWorkspaceIsNotConnected() {
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(connection);

            assertChangeWithoutAct(ActivityEventType.PULL_REQUEST_OPENED);
        }

        @Test
        void shouldKeepTheChangeWithoutAnActWhenThePersonIsErased() {
            databaseTestUtils.erase(
                    Objects.requireNonNull(gitProvider.getId()),
                    reviewer.getNativeId().toString(),
                    null);

            assertChangeWithoutAct(ActivityEventType.COMMENT_CREATED);
        }

        @Test
        void shouldRefuseAnActOutsideTheTransactionOfItsChange() {
            assertThatThrownBy(() -> activityEventService.record(
                            testWorkspace.getId(),
                            ActivityEventType.ISSUE_CREATED,
                            EveryActivityEvent.CREATED,
                            testUser.getId(),
                            testRepository.getId(),
                            ActivityTargetType.ISSUE,
                            events.issue()))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThat(acts()).isEmpty();
        }

        @Test
        void shouldAddTheActWhenTheAuthorBecomesKnown() {
            jdbc.update(
                    "UPDATE issue SET author_id=NULL, state='MERGED', is_merged=true, created_at=?, merged_at=? WHERE id=?",
                    Timestamp.from(EveryActivityEvent.CREATED),
                    Timestamp.from(EveryActivityEvent.MERGED),
                    events.pullRequest());
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(ignored -> publisher.publishEvent(new ScmDomainEvent.PullRequestMerged(
                            ScmEventPayload.PullRequestData.from(
                                    pullRequests.findById(events.pullRequest()).orElseThrow()),
                            EventContext.forSync(
                                    testWorkspace.getId(),
                                    events.repository(),
                                    IdentityProviderType.GITHUB,
                                    EveryActivityEvent.ARRIVED))));
            assertThat(acts()).isEmpty();

            jdbc.update("UPDATE issue SET author_id=? WHERE id=?", testUser.getId(), events.pullRequest());
            reconciler.reconcileRepository(testWorkspace.getId(), testRepository.getId());

            assertThat(acts())
                    .filteredOn(act -> act.contains(" pull_request "))
                    .containsExactlyInAnyOrderElementsOf(expectedActs().stream()
                            .filter(act ->
                                    act.startsWith("PULL_REQUEST_OPENED ") || act.startsWith("PULL_REQUEST_MERGED "))
                            .toList());
        }

        private void assertChangeWithoutAct(ActivityEventType type) {
            change(type);

            assertThat(titleOfTheWork()).isEqualTo(type.name());
            assertThat(acts()).isEmpty();
        }

        /** Stores a change of the work and publishes its event in one transaction, as the handler of an event does. */
        private void change(ActivityEventType type) {
            new TransactionTemplate(transactionManager).executeWithoutResult(ignored -> {
                jdbc.update("UPDATE issue SET title=? WHERE id=?", type.name(), events.pullRequest());
                publisher.publishEvent(events.of(type));
            });
        }

        private @Nullable String titleOfTheWork() {
            return jdbc.queryForObject("SELECT title FROM issue WHERE id=?", String.class, events.pullRequest());
        }

        private List<String> acts() {
            return jdbc.query(
                    "SELECT * FROM activity_event WHERE workspace_id=?",
                    (row, index) -> String.join(
                            " ",
                            row.getString("event_type"),
                            row.getTimestamp("occurred_at").toInstant().toString(),
                            row.getString("actor_id"),
                            row.getString("repository_id"),
                            row.getString("target_type"),
                            row.getString("target_id"),
                            row.getString("event_key")),
                    testWorkspace.getId());
        }

        private List<ActivityEventType> shownKinds() {
            return ACTS.lines()
                    .map(line -> ActivityEventType.valueOf(line.substring(0, line.indexOf(' '))))
                    .toList();
        }

        private List<String> expectedActs() {
            var moments = Map.of(
                    "created", EveryActivityEvent.CREATED,
                    "closed", EveryActivityEvent.CLOSED,
                    "merged", EveryActivityEvent.MERGED,
                    "submitted", EveryActivityEvent.SUBMITTED);
            var people = Map.of("author", events.author(), "reviewer", events.reviewer());
            var targets = Map.of(
                    "pull_request", events.pullRequest(),
                    "issue", events.issue(),
                    "review", events.review(),
                    "issue_comment", events.comment(),
                    "review_comment", events.reviewComment());
            return ACTS.lines()
                    .map(line -> {
                        var act = line.split(" ", -1);
                        var moment = Objects.requireNonNull(moments.get(act[1]));
                        String target = String.valueOf(targets.get(act[3]));
                        String kind = ActivityEventType.valueOf(act[0]).getValue();
                        return String.join(
                                " ",
                                act[0],
                                moment.toString(),
                                String.valueOf(people.get(act[2])),
                                String.valueOf(testRepository.getId()),
                                act[3],
                                target,
                                kind + ":" + target + ":" + moment.toEpochMilli());
                    })
                    .toList();
        }

        private PullRequest pullRequest() {
            var pull = new PullRequest();
            pull.setNativeId(95001L);
            pull.setNumber(31);
            pull.setTitle("Before");
            pull.setState(Issue.State.OPEN);
            pull.setAuthor(testUser);
            pull.setRepository(testRepository);
            pull.setProviderId(Objects.requireNonNull(gitProvider.getId()));
            pull.setBaseRefName("main");
            pull.setHeadRefName("work");
            pull.setHtmlUrl("https://github.com/test-org/test-repo/pull/31");
            pull.setHeadRefOid("a".repeat(40));
            pull.setBaseRefOid("b".repeat(40));
            pull.setCreatedAt(EveryActivityEvent.CREATED);
            pull.setUpdatedAt(EveryActivityEvent.UPDATED);
            return pullRequests.saveAndFlush(pull);
        }
    }

    /** The upgrade writes the acts that an earlier release stored as events and did not deliver. */
    @Nested
    class WaitingEventsOfAnEarlierRelease {
        private static final String NAME = "de.tum.cit.aet.hephaestus.work.activity" + ".ActivityFact";
        private static final String OLD_NAME = "de.tum.cit.aet.hephaestus.activity" + ".ActivityFact";
        private static final String OTHER_EVENT = "test.OtherEvent";

        @Test
        void shouldWriteTheActOfEachWaitingEventAndRemoveTheEvents() throws Exception {
            String waiting = "\"actorId\":" + testUser.getId() + ",\"repositoryId\":" + testRepository.getId();
            stored(
                    NAME,
                    false,
                    "pull_request.opened",
                    "2026-01-10T01:00:00.123999999Z",
                    waiting,
                    "pull_request",
                    1,
                    null);
            stored(OLD_NAME, false, "pull_request.merged", "2026-01-10T04:00:00Z", waiting, "pull_request", 1, null);
            stored(NAME, false, "pull_request.ready", "2026-01-10T02:00:00Z", waiting, "pull_request", 1, "1:ready");
            // The act of this one is there, because the server stopped before it removed the event.
            stored(NAME, false, "issue.closed", "2026-01-10T03:00:00.5Z", waiting, "issue", 2, null);
            record(
                    testWorkspace.getId(),
                    ActivityEventType.ISSUE_CLOSED,
                    Instant.parse("2026-01-10T03:00:00.5Z"),
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.ISSUE,
                    2L);
            String nobody = "\"repositoryId\":" + testRepository.getId();
            stored(NAME, false, "issue.reopened", "2026-01-10T08:00:00Z", nobody, "issue", 3, null);
            stored(NAME, true, "commit.created", "2026-01-10T07:00:00Z", waiting, "commit", 4, null);
            stored(OTHER_EVENT, false, "commit.created", "2026-01-10T07:00:00Z", waiting, "commit", 5, null);

            upgrade();

            assertThat(keys())
                    .containsExactlyInAnyOrder(
                            "pull_request.opened:1:1768006800123",
                            "pull_request.merged:1:1768017600000",
                            "pull_request.ready:1:1:ready",
                            "issue.closed:2:1768014000500",
                            "issue.reopened:3:1768032000000");
            assertThat(activityEventRepository.findAll())
                    .filteredOn(act -> act.getEventType() == ActivityEventType.PULL_REQUEST_MERGED)
                    .singleElement()
                    .satisfies(act -> {
                        assertThat(act.getOccurredAt()).isEqualTo("2026-01-10T04:00:00Z");
                        assertThat(act.getActorId()).isEqualTo(testUser.getId());
                        assertThat(act.getRepositoryId()).isEqualTo(testRepository.getId());
                        assertThat(act.getTargetType()).isEqualTo("pull_request");
                    });
            assertThat(storedEvents()).containsExactly(OTHER_EVENT);
        }

        @Test
        void shouldWriteNoActThatTheServerWouldRefuse() throws Exception {
            var erased = new User();
            erased.setNativeId(12347L);
            erased.setLogin("erased");
            erased.setAvatarUrl("");
            erased.setHtmlUrl("");
            erased.setType(User.Type.USER);
            erased.setProviderId(Objects.requireNonNull(gitProvider.getId()));
            erased = userRepository.save(erased);
            long issueOfErased = issue("ISSUE", 95008L, 33, erased);
            long commitWithErased = commitWith(erased);
            databaseTestUtils.erase(
                    Objects.requireNonNull(gitProvider.getId()),
                    erased.getNativeId().toString(),
                    null);
            var elsewhere = repositoryRepository.save(repository(67891L, "test-org/elsewhere"));
            String here = "\"repositoryId\":" + testRepository.getId();
            String at = "2026-01-10T01:00:00Z";
            stored(NAME, false, "issue.created", at, "\"actorId\":" + erased.getId() + "," + here, "issue", 1, null);
            stored(NAME, false, "issue.created", at, here, "issue", issueOfErased, null);
            stored(NAME, false, "issue.created", at, "\"actorId\":999999999," + here, "issue", 3, null);
            stored(NAME, false, "commit.created", at, here, "commit", commitWithErased, null);
            stored(NAME, false, "issue.created", at, "\"repositoryId\":" + elsewhere.getId(), "issue", 4, null);
            event(
                    NAME,
                    false,
                    "{\"workspaceId\":999999999,\"eventType\":\"issue.deleted\",\"occurredAt\":\"" + at
                            + "\",\"targetType\":\"issue\",\"targetId\":5}");

            upgrade();

            assertThat(keys()).isEmpty();
            assertThat(storedEvents()).isEmpty();
        }

        @Test
        void shouldKeepAReviewThatOnlyRepliesAsItsComments() throws Exception {
            long pull = issue("PULL_REQUEST", 95009L, 34, testUser);
            long root = comment(pull, review(pull, 95010L, testUser), 95011L, null);
            long recorded = review(pull, 95012L, testUser);
            long reply = comment(pull, recorded, 95013L, root);
            long waiting = review(pull, 95014L, testUser);
            comment(pull, waiting, 95015L, root);
            String at = "2026-01-10T01:00:00Z";
            record(
                    testWorkspace.getId(),
                    ActivityEventType.REVIEW_APPROVED,
                    Instant.parse(at),
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.REVIEW,
                    recorded);
            // Recorded before its reply was known, so the server did not see that the review only replies.
            jdbc.update(
                    "UPDATE activity_event SET event_type='REVIEW_COMMENTED', event_key='review.commented:early' WHERE target_id=?",
                    recorded);
            String by = "\"actorId\":" + testUser.getId() + ",\"repositoryId\":" + testRepository.getId();
            stored(NAME, false, "review_comment.created", at, by, "review_comment", reply, null);
            stored(NAME, false, "review.commented", at, by, "review", waiting, null);

            upgrade();

            assertThat(keys()).containsExactly("review_comment.created:" + reply + ":1768006800000");
            assertThat(storedEvents()).isEmpty();
        }

        private long comment(long pull, long review, long nativeId, @Nullable Long parent) {
            long thread =
                    Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,state)
                VALUES (?,?,?,'UNRESOLVED') RETURNING id
                """, Long.class, nativeId, gitProvider.getId(), pull));
            return Objects.requireNonNull(jdbc.queryForObject(
                    """
                INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,review_id,thread_id,
                    author_id,created_at,in_reply_to_id,line,original_line,path,body,html_url)
                VALUES (?,?,?,?,?,?,now(),?,1,1,'file.java','Comment','https://example.com/comment') RETURNING id
                """, Long.class, nativeId, gitProvider.getId(), pull, review, thread, testUser.getId(), parent));
        }

        /** A commit whose own author is unknown, with {@code person} as its co-author. */
        private long commitWith(User person) {
            long commit = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO git_commit(sha,message,authored_at,committed_at,additions,deletions,changed_files,
                    repository_id)
                VALUES (repeat('c',40),'Work',now(),now(),0,0,0,?) RETURNING id
                """, Long.class, testRepository.getId()));
            jdbc.update(
                    "INSERT INTO commit_contributor(commit_id,user_id,role,email,ordinal) VALUES (?,?,'CO_AUTHOR','',1)",
                    commit,
                    person.getId());
            return commit;
        }

        @Test
        void shouldWriteNoActWhenTheWorkspaceIsNotConnected() throws Exception {
            ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(connection);
            String by = "\"actorId\":" + testUser.getId() + ",\"repositoryId\":" + testRepository.getId();
            stored(NAME, false, "issue.created", "2026-01-10T01:00:00Z", by, "issue", 1, null);

            upgrade();

            assertThat(keys()).isEmpty();
            assertThat(storedEvents()).isEmpty();
        }

        @Test
        void shouldTakeTheRemovedStoreOutOfOpenRequestsAndKeepAReceipt() throws Exception {
            for (String state : List.of("PREVIEW", "ERASING", "FAILED"))
                request(state, "{\"activity_publication\":{}}");
            request("COMPLETE", null);

            upgrade();

            assertThat(jdbc.queryForList(
                            "SELECT concat_ws(' ',state,selections_json,counts_json,completed_json) FROM person_data_request",
                            String.class))
                    .containsExactlyInAnyOrder(
                            "PREVIEW {} {\"activity_event\": 2} {}",
                            "ERASING {} {\"activity_event\": 2} {}",
                            "FAILED {} {\"activity_event\": 2} {}",
                            "COMPLETE {\"activity_event\":2,\"activity_publication\":1} {\"activity_publication\":{\"count\":1}}");
        }

        @Test
        void shouldKeepTheFinishedExportOfAnotherPersonInAWorkspaceOfTheRequest() throws Exception {
            long person = Objects.requireNonNull(schemaOwner.queryForObject(
                    "INSERT INTO account(display_name) VALUES ('Another person') RETURNING id", Long.class));
            schemaOwner.update(
                    "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,now(),now())",
                    UUID.randomUUID(),
                    testWorkspace.getId(),
                    person);
            request(
                    "FAILED",
                    "{\"activity_publication\":{},\"conversation_entry_tool_result_copy\":{\"rows\":[{\"columns\":{\"workspace_id\":"
                            + testWorkspace.getId() + "}}]}}");
            schemaOwner.update(
                    ReadyExportFence.CTE + "INSERT INTO account_export(account_id,status,expires_at,payload)"
                            + " SELECT ?,'READY',now()+interval '1 day','\\x01' FROM fence",
                    person,
                    person);

            upgrade();

            assertThat(schemaOwner.queryForMap(
                            "SELECT status, encode(payload,'hex') AS payload FROM account_export WHERE account_id=?",
                            person))
                    .containsEntry("status", "READY")
                    .containsEntry("payload", "01");
        }

        private void request(String state, @Nullable String selections) {
            jdbc.update(
                    """
                    INSERT INTO person_data_request(id,state,selections_json,counts_json,completed_json,created_at,expires_at,version)
                    VALUES (gen_random_uuid(),?,?,?,?,now(),now(),0)
                    """,
                    state,
                    selections,
                    "{\"activity_event\":2,\"activity_publication\":1}",
                    "{\"activity_publication\":{\"count\":1}}");
        }

        private void stored(
                String name,
                boolean completed,
                String kind,
                String at,
                String actorAndRepository,
                String target,
                long id,
                @Nullable String sourceKey) {
            event(
                    name,
                    completed,
                    "{\"workspaceId\":" + testWorkspace.getId() + ",\"eventType\":\"" + kind + "\",\"occurredAt\":\""
                            + at + "\"," + actorAndRepository + ",\"targetType\":\"" + target + "\",\"targetId\":"
                            + id + (sourceKey == null ? "" : ",\"sourceKey\":\"" + sourceKey + "\"") + "}");
        }

        private void event(String name, boolean completed, String json) {
            jdbc.update("""
                    INSERT INTO event_publication(id,listener_id,event_type,serialized_event,publication_date,completion_date)
                    VALUES (gen_random_uuid(),'test',?,?,now(),CASE WHEN ? THEN now() END)
                    """, name, json, completed);
        }

        private List<@Nullable String> storedEvents() {
            return jdbc.queryForList(
                    "SELECT event_type FROM event_publication WHERE event_type IN (?,?,?)",
                    String.class,
                    NAME,
                    OLD_NAME,
                    OTHER_EVENT);
        }

        private List<@Nullable String> keys() {
            return jdbc.queryForList(
                    "SELECT event_key FROM activity_event WHERE workspace_id=?", String.class, testWorkspace.getId());
        }

        /** Runs the change sets of the changelog again, as its owner: the test database already has them. */
        private void upgrade() throws Exception {
            var files = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:db/changelog/next/*-refactor-activity-with-its-change.xml");
            assertThat(files).hasSize(1);
            try (var connection =
                            Objects.requireNonNull(schemaOwner.getDataSource()).getConnection();
                    var liquibase = new Liquibase(
                            "db/changelog/next/" + files[0].getFilename(),
                            new ClassLoaderResourceAccessor(),
                            DatabaseFactory.getInstance()
                                    .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                var log = liquibase.getDatabaseChangeLog();
                // This change set runs before the ledger key gains its connection column.
                schemaOwner.execute(
                        "CREATE UNIQUE INDEX replay_activity_key ON activity_event(workspace_id,event_key)");
                try {
                    for (var change : log.getChangeSets()) change.execute(log, liquibase.getDatabase());
                } finally {
                    schemaOwner.execute("DROP INDEX replay_activity_key");
                }
            }
        }
    }

    @Nested
    class EventRecording {

        @Test
        void persistsEventWithAllFields() {
            Instant occurredAt = Instant.parse("2024-01-15T10:30:00Z");

            boolean result = record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            assertThat(result).isTrue();

            List<ActivityEvent> events = activityEventRepository.findAll();
            assertThat(events).hasSize(1);

            ActivityEvent event = events.get(0);
            assertThat(event.getEventType()).isEqualTo(ActivityEventType.PULL_REQUEST_OPENED);
            assertThat(event.getOccurredAt()).isEqualTo(occurredAt);
            assertThat(event.getActorId()).isEqualTo(testUser.getId());
            assertThat(event.getRepositoryId()).isEqualTo(testRepository.getId());
            assertThat(event.getConnectionId()).isEqualTo(connection.getId());
            assertThat(event.getWorkspaceId()).isEqualTo(testWorkspace.getId());
            assertThat(event.getTargetType()).isEqualTo(ActivityTargetType.PULL_REQUEST.getValue());
            assertThat(event.getTargetId()).isEqualTo(100L);
        }

        @Test
        void persistsEventWithoutOptionalFields() {
            boolean result = record(
                    testWorkspace.getId(),
                    ActivityEventType.ISSUE_CREATED,
                    Instant.now(),
                    null, // No actor (system event)
                    null, // No repository
                    ActivityTargetType.ISSUE,
                    200L);

            assertThat(result).isTrue();

            List<ActivityEvent> events = activityEventRepository.findAll();
            assertThat(events).hasSize(1);
            assertThat(events.get(0).getActorId()).isNull();
            assertThat(events.get(0).getRepositoryId()).isNull();
        }
    }

    @Nested
    class Idempotency {

        @Test
        void rejectsDuplicateEvents() {
            Instant occurredAt = Instant.now();

            // First record - should succeed
            boolean first = record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            // Second record with same key - should be rejected
            boolean second = record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            assertThat(first).isTrue();
            assertThat(second).isFalse();
            assertThat(activityEventRepository.findAll()).hasSize(1);
        }

        @Test
        void allowsSameEventTypeWithDifferentTimestamps() {
            Instant time1 = Instant.parse("2024-01-15T10:00:00Z");
            Instant time2 = Instant.parse("2024-01-15T11:00:00Z");

            boolean first = record(
                    testWorkspace.getId(),
                    ActivityEventType.REVIEW_APPROVED,
                    time1,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.REVIEW,
                    100L);

            boolean second = record(
                    testWorkspace.getId(),
                    ActivityEventType.REVIEW_APPROVED,
                    time2,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.REVIEW,
                    100L);

            assertThat(first).isTrue();
            assertThat(second).isTrue();
            assertThat(activityEventRepository.findAll()).hasSize(2);
        }
    }

    /** The activity of one provider event is one row, whichever path reports it and however often. */
    @Nested
    class OneEventIdentity {

        private final Instant closedAt = Instant.parse("2024-01-15T10:00:00Z");

        @Test
        void shouldAddNoCloseToAnEntryRecordedBeforeSourceKeys() {
            long issueId = issue("ISSUE", 301L, 12, testUser);
            jdbc.update(
                    "UPDATE issue SET state='CLOSED', closed_at=? WHERE id=?",
                    java.sql.Timestamp.from(closedAt),
                    issueId);
            // The entry an earlier release wrote for this close, with the key shape it wrote.
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(ignored -> activityEventRepository.insertIfAbsent(
                            UUID.randomUUID(),
                            "issue.closed:" + issueId + ":" + closedAt.toEpochMilli(),
                            "ISSUE_CLOSED",
                            closedAt,
                            testUser.getId(),
                            testWorkspace.getId(),
                            testRepository.getId(),
                            "issue",
                            issueId));
            var issue = new Issue();
            issue.setId(issueId);
            issue.setNativeId(301L);
            issue.setProviderId(gitProvider.getId());
            issue.setNumber(12);
            issue.setTitle("Closed issue");
            issue.setState(Issue.State.CLOSED);
            issue.setAuthor(testUser);
            issue.setRepository(testRepository);
            issue.setClosedAt(closedAt);
            var closed = ScmEventPayload.IssueData.from(issue);

            // The hook redelivers the close, and a sync reads the closed issue again. Each has a
            // transaction of its own.
            var byHook = new ScmDomainEvent.IssueClosed(closed, "completed", webhook());
            var bySync = new ScmDomainEvent.IssueClosed(
                    closed,
                    "completed",
                    EventContext.forSync(testWorkspace.getId(), null, IdentityProviderType.GITLAB, Instant.now()));
            for (var event : List.of(byHook, bySync)) {
                new TransactionTemplate(transactionManager)
                        .executeWithoutResult(ignored -> publisher.publishEvent(event));
            }

            assertThat(rows(ActivityEventType.ISSUE_CLOSED, issueId)).isEqualTo(1);
        }

        private EventContext webhook() {
            return new EventContext(
                    UUID.randomUUID(),
                    Instant.now(),
                    testWorkspace.getId(),
                    null,
                    DataSource.WEBHOOK,
                    "edited",
                    "hook",
                    IdentityProviderType.GITHUB);
        }

        private long rows(ActivityEventType type, long targetId) {
            return activityEventRepository.findAll().stream()
                    .filter(row -> row.getEventType() == type && row.getTargetId() == targetId)
                    .count();
        }
    }

    @Nested
    class WorkspaceValidation {

        @Test
        void returnsFalseForNonExistentWorkspace() {
            boolean result = record(
                    999999L, // Non-existent workspace ID
                    ActivityEventType.PULL_REQUEST_OPENED,
                    Instant.now(),
                    testUser.getId(),
                    null, // No repository, so the workspace is the only reason to refuse
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            assertThat(result).isFalse();
            assertThat(activityEventRepository.findAll()).isEmpty();
        }
    }

    @Nested
    class EventKeyGeneration {

        @Test
        void anUnboundFactCannotBlockANewObservationOrAcquireItsConnection() {
            Instant time = Instant.parse("2024-01-15T10:30:00Z");
            var workspace = testWorkspace.getId();
            String key = ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, 42L, time);
            jdbc.update("""
                INSERT INTO activity_event(id,workspace_id,event_key,event_type,occurred_at)
                VALUES (gen_random_uuid(),?,?,'PULL_REQUEST_OPENED',?)
                """, workspace, key, Timestamp.from(time));
            for (int attempt = 0; attempt < 2; attempt++)
                assertThat(record(
                                workspace,
                                ActivityEventType.PULL_REQUEST_OPENED,
                                time,
                                testUser.getId(),
                                testRepository.getId(),
                                ActivityTargetType.PULL_REQUEST,
                                42L))
                        .isEqualTo(attempt == 0);
            assertThat(jdbc.queryForList(
                            "SELECT connection_id FROM activity_event WHERE workspace_id=? AND event_key=?",
                            Long.class,
                            workspace,
                            key))
                    .containsExactlyInAnyOrder(null, connection.getId());
        }

        @Test
        void generatesCorrectEventKey() {
            Instant occurredAt = Instant.parse("2024-01-15T10:30:00.000Z");

            record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    42L);

            List<ActivityEvent> events = activityEventRepository.findAll();
            assertThat(events).hasSize(1);

            String expectedKey = String.format("pull_request.opened:42:%d", occurredAt.toEpochMilli());
            assertThat(events.get(0).getEventKey()).isEqualTo(expectedKey);
        }
    }
}
