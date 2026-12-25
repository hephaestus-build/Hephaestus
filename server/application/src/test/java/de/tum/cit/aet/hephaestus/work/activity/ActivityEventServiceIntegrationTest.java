package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.RowTrigger;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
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
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private ActivityScmFacts scm;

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
        setupTestData();
    }

    private void setupTestData() {
        String organization = Unique.name("test-org");

        // Create workspace
        testWorkspace = new Workspace();
        testWorkspace.setWorkspaceSlug(Unique.name("test-workspace"));
        testWorkspace.setDisplayName("Test Workspace");
        testWorkspace.setAccountLogin(organization);
        testWorkspace.setAccountType(AccountType.ORG);
        testWorkspace = workspaceRepository.save(testWorkspace);

        // A server of this test alone, so its people and work need no IDs of their own.
        gitProvider = IdentityProviderFixtures.provider(
                gitProviderRepository,
                IdentityProviderType.GITHUB,
                "https://" + Unique.name("github") + ".example.test");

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

        testRepository = repositoryRepository.save(repository(67890L, organization + "/test-repo"));
        connection = new Connection(
                testWorkspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(gitProvider.getServerUrl()));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        jdbc.update(
                "INSERT INTO repository_to_monitor(workspace_id,name_with_owner,native_id,generated_paths) VALUES (?,?,?,'[]')",
                testWorkspace.getId(),
                testRepository.getNameWithOwner(),
                testRepository.getNativeId());
    }

    /** The activity of the workspace of this test: other tests record theirs meanwhile. */
    private List<ActivityEvent> recorded() {
        return activityEventRepository.findAllById(jdbc.query(
                "SELECT id FROM activity_event WHERE workspace_id = ?",
                (row, _) -> row.getObject("id", UUID.class),
                testWorkspace.getId()));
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

    /** The act and the change it is about are one transaction: both are stored, or neither is. */
    @Nested
    class WithItsChange {
        /** The kind, its moment, its actor and what it is about; then the source key, where the kind has one. */
        private static final String ACTS = """
            PULL_REQUEST_OPENED created author pull_request
            PULL_REQUEST_MERGED merged author pull_request
            PULL_REQUEST_CLOSED closed author pull_request
            PULL_REQUEST_REOPENED updated author pull_request source-key
            PULL_REQUEST_READY updated author pull_request source-key
            PULL_REQUEST_DRAFTED updated author pull_request source-key
            PULL_REQUEST_SYNCHRONIZED updated author pull_request source-key
            PULL_REQUEST_LABELED updated author pull_request
            PULL_REQUEST_UNLABELED updated author pull_request
            REVIEW_APPROVED submitted reviewer review
            REVIEW_CHANGES_REQUESTED submitted reviewer review
            REVIEW_COMMENTED submitted reviewer review
            REVIEW_UNKNOWN submitted reviewer review
            REVIEW_DISMISSED updated reviewer review ID:dismissed:2026-01-10T02:00:00Z
            REVIEW_EDITED submitted reviewer review
            COMMENT_CREATED created reviewer issue_comment
            COMMENT_UPDATED updated reviewer issue_comment ID:edited:2026-01-10T02:00:00Z:4fe2a89
            COMMENT_DELETED arrived nobody issue_comment
            REVIEW_COMMENT_CREATED created reviewer review_comment
            REVIEW_COMMENT_EDITED updated reviewer review_comment ID:edited:2026-01-10T02:00:00Z:4fe2a89
            REVIEW_COMMENT_DELETED arrived nobody review_comment
            REVIEW_THREAD_RESOLVED resolved reviewer review_thread ID:resolved:2026-01-10T06:00:00Z
            REVIEW_THREAD_UNRESOLVED arrived reviewer review_thread
            ISSUE_CREATED created author issue
            ISSUE_CLOSED closed author issue
            ISSUE_REOPENED updated author issue source-key
            ISSUE_DELETED arrived nobody issue
            ISSUE_LABELED updated author issue
            ISSUE_UNLABELED updated author issue
            ISSUE_TYPED updated author issue
            ISSUE_UNTYPED updated author issue
            COMMIT_CREATED authored author commit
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

        @Test
        void shouldStoreEachKindOfActWithItsChangeOnceHoweverOftenTheEventArrives() {
            for (var type : ActivityEventType.values()) {
                change(type);
                change(type);

                assertThat(titleOfTheWork()).isEqualTo(type.name());
            }

            assertThat(acts()).containsExactlyInAnyOrderElementsOf(expectedActs());
        }

        @Test
        void shouldKeepNeitherTheChangeNorTheActWhenAnActCannotBeWrittenAndStoreBothWhenTheEventComesAgain() {
            try (var _ =
                    RowTrigger.refusing("activity_event", "INSERT", "NEW.workspace_id = " + testWorkspace.getId())) {
                for (var type : ActivityEventType.values()) {
                    assertThatThrownBy(() -> change(type)).as(type.name()).hasMessageContaining("refused by a test");
                }
                assertThat(titleOfTheWork()).isEqualTo("Before");
                assertThat(acts()).isEmpty();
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
                            events.issue(),
                            null))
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

        private List<String> expectedActs() {
            var moments = Map.of(
                    "created", EveryActivityEvent.CREATED,
                    "updated", EveryActivityEvent.UPDATED,
                    "closed", EveryActivityEvent.CLOSED,
                    "merged", EveryActivityEvent.MERGED,
                    "submitted", EveryActivityEvent.SUBMITTED,
                    "resolved", EveryActivityEvent.RESOLVED,
                    "authored", EveryActivityEvent.AUTHORED,
                    "arrived", EveryActivityEvent.ARRIVED);
            var people = Map.of("author", events.author(), "reviewer", events.reviewer());
            var targets = Map.of(
                    "pull_request", events.pullRequest(),
                    "issue", events.issue(),
                    "review", events.review(),
                    "issue_comment", events.comment(),
                    "review_comment", events.reviewComment(),
                    "review_thread", events.reviewThread(),
                    "commit", events.commit());
            return ACTS.lines()
                    .map(line -> {
                        var act = line.split(" ", -1);
                        var moment = Objects.requireNonNull(moments.get(act[1]));
                        String target = String.valueOf(targets.get(act[3]));
                        String key =
                                act.length > 4 ? act[4].replace("ID", target) : Long.toString(moment.toEpochMilli());
                        String kind = ActivityEventType.valueOf(act[0]).getValue();
                        return String.join(
                                " ",
                                act[0],
                                moment.toString(),
                                String.valueOf(people.get(act[2])),
                                String.valueOf(testRepository.getId()),
                                act[3],
                                target,
                                kind + ":" + target + ":" + key);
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
        private final String listener = Unique.name("test");
        private final List<UUID> requests = new ArrayList<>();

        /** No server knows these events, and the open requests are of nobody. */
        @AfterEach
        void removeTheRowsThatNoServerWrote() {
            jdbc.update("DELETE FROM event_publication WHERE listener_id=?", listener);
            requests.forEach(id -> jdbc.update("DELETE FROM person_data_request WHERE id=?", id));
        }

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
            activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.ISSUE_CLOSED,
                    Instant.parse("2026-01-10T03:00:00.5Z"),
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.ISSUE,
                    2L);
            String nobody = "\"repositoryId\":" + testRepository.getId();
            stored(NAME, false, "issue.deleted", "2026-01-10T08:00:00Z", nobody, "issue", 3, null);
            stored(NAME, true, "commit.created", "2026-01-10T07:00:00Z", waiting, "commit", 4, null);
            stored(OTHER_EVENT, false, "commit.created", "2026-01-10T07:00:00Z", waiting, "commit", 5, null);

            upgrade();

            assertThat(keys())
                    .containsExactlyInAnyOrder(
                            "pull_request.opened:1:1768006800123",
                            "pull_request.merged:1:1768017600000",
                            "pull_request.ready:1:1:ready",
                            "issue.closed:2:1768014000500",
                            "issue.deleted:3:1768032000000");
            assertThat(recorded())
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
            activityEventService.record(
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
                            "SELECT concat_ws(' ',state,selections_json,counts_json,completed_json) FROM person_data_request"
                                    + " WHERE id = ANY(?)",
                            String.class,
                            (Object) requests.toArray(UUID[]::new)))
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
            UUID id = UUID.randomUUID();
            requests.add(id);
            jdbc.update(
                    """
                    INSERT INTO person_data_request(id,state,selections_json,counts_json,completed_json,created_at,expires_at,version)
                    VALUES (?,?,?,?,?,now(),now(),0)
                    """,
                    id,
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
                    VALUES (gen_random_uuid(),?,?,?,now(),CASE WHEN ? THEN now() END)
                    """, listener, name, json, completed);
        }

        private List<@Nullable String> storedEvents() {
            return jdbc.queryForList(
                    "SELECT event_type FROM event_publication WHERE listener_id=?", String.class, listener);
        }

        private List<@Nullable String> keys() {
            return jdbc.queryForList(
                    "SELECT event_key FROM activity_event WHERE workspace_id=?", String.class, testWorkspace.getId());
        }

        /**
         * Runs the change sets of the changelog again, as its owner: the test database already has them. The change
         * gives up when an open transaction of another test holds a table for too long. Then it has changed nothing.
         */
        private void upgrade() {
            await().atMost(Duration.ofSeconds(60))
                    .ignoreExceptionsMatching(
                            refused -> NestedExceptionUtils.getMostSpecificCause(refused) instanceof SQLException locked
                                    && "55P03".equals(locked.getSQLState()))
                    .until(() -> {
                        upgradeOnce();
                        return true;
                    });
        }

        private void upgradeOnce() throws Exception {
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
                for (var change : log.getChangeSets()) change.execute(log, liquibase.getDatabase());
            }
        }
    }

    @Nested
    class EventRecording {

        @Test
        void persistsEventWithAllFields() {
            Instant occurredAt = Instant.parse("2024-01-15T10:30:00Z");

            boolean result = activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            assertThat(result).isTrue();

            List<ActivityEvent> events = recorded();
            assertThat(events).hasSize(1);

            ActivityEvent event = events.get(0);
            assertThat(event.getEventType()).isEqualTo(ActivityEventType.PULL_REQUEST_OPENED);
            assertThat(event.getOccurredAt()).isEqualTo(occurredAt);
            assertThat(event.getActorId()).isEqualTo(testUser.getId());
            assertThat(event.getRepositoryId()).isEqualTo(testRepository.getId());
            assertThat(event.getWorkspaceId()).isEqualTo(testWorkspace.getId());
            assertThat(event.getTargetType()).isEqualTo(ActivityTargetType.PULL_REQUEST.getValue());
            assertThat(event.getTargetId()).isEqualTo(100L);
        }

        @Test
        void persistsEventWithoutOptionalFields() {
            boolean result = activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.ISSUE_CREATED,
                    Instant.now(),
                    null, // No actor (system event)
                    null, // No repository
                    ActivityTargetType.ISSUE,
                    200L);

            assertThat(result).isTrue();

            List<ActivityEvent> events = recorded();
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
            boolean first = activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            // Second record with same key - should be rejected
            boolean second = activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    100L);

            assertThat(first).isTrue();
            assertThat(second).isFalse();
            assertThat(recorded()).hasSize(1);
        }

        @Test
        void allowsSameEventTypeWithDifferentTimestamps() {
            Instant time1 = Instant.parse("2024-01-15T10:00:00Z");
            Instant time2 = Instant.parse("2024-01-15T11:00:00Z");

            boolean first = activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.REVIEW_APPROVED,
                    time1,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.REVIEW,
                    100L);

            boolean second = activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.REVIEW_APPROVED,
                    time2,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.REVIEW,
                    100L);

            assertThat(first).isTrue();
            assertThat(second).isTrue();
            assertThat(recorded()).hasSize(2);
        }
    }

    /** The activity of one provider event is one row, whichever path reports it and however often. */
    @Nested
    class OneEventIdentity {

        private final Instant closedAt = Instant.parse("2024-01-15T10:00:00Z");

        @Test
        void shouldAddNoCloseToAnEntryRecordedBeforeSourceKeys() {
            // The entry an earlier release wrote for this close, with the key shape it wrote.
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(ignored -> activityEventRepository.insertIfAbsent(
                            UUID.randomUUID(),
                            "issue.closed:301:" + closedAt.toEpochMilli(),
                            "ISSUE_CLOSED",
                            closedAt,
                            testUser.getId(),
                            testWorkspace.getId(),
                            testRepository.getId(),
                            "issue",
                            301L));
            var listener = listener(scm);
            var issue = new Issue();
            issue.setId(301L);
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
                        .executeWithoutResult(ignored -> listener.onIssueClosed(event));
            }

            assertThat(rows(ActivityEventType.ISSUE_CLOSED, 301L)).isEqualTo(1);
        }

        @Test
        void shouldRecordTwoReopensThatTheProviderDatesApart() {
            for (var reopenedAt : List.of(closedAt, closedAt.plusSeconds(60), closedAt)) {
                inTransaction(() -> activityEventService.record(
                        testWorkspace.getId(),
                        ActivityEventType.ISSUE_REOPENED,
                        Instant.now(),
                        testUser.getId(),
                        testRepository.getId(),
                        ActivityTargetType.ISSUE,
                        302L,
                        ScmEventIdentity.transition(302L, "reopened", reopenedAt)));
            }

            assertThat(rows(ActivityEventType.ISSUE_REOPENED, 302L)).isEqualTo(2);
        }

        @Test
        void shouldRecordARedeliveredCommentEditOnceAndTwoEditsInOneSecondTwice() {
            var listener = listener(scm);
            var edit = commentEdit(closedAt, "First words");
            var secondEditInTheSameSecond = commentEdit(closedAt, "Second words");

            for (var event : List.of(edit, edit, secondEditInTheSameSecond, secondEditInTheSameSecond)) {
                inTransaction(() -> listener.onCommentUpdated(event));
            }

            assertThat(rows(ActivityEventType.COMMENT_UPDATED, 303L)).isEqualTo(2);
        }

        @Test
        void shouldRecordARedeliveredReviewCommentEditOnce() {
            var listener = listener(scm);
            var comment = new ScmEventPayload.ReviewCommentData(
                    306L,
                    "Edited note",
                    "src/Main.java",
                    3,
                    null,
                    null,
                    testUser.getId(),
                    closedAt.minusSeconds(600),
                    closedAt,
                    53L,
                    testRepository.getId());
            var edit = new ScmDomainEvent.ReviewCommentEdited(comment, 53L, Set.of("body"), webhook());

            inTransaction(() -> listener.onReviewCommentEdited(edit));
            inTransaction(() -> listener.onReviewCommentEdited(edit));

            assertThat(rows(ActivityEventType.REVIEW_COMMENT_EDITED, 306L)).isEqualTo(1);
        }

        @Test
        void shouldRecordEachDismissalOfOneReviewOnceEvenWhenGitLabDismissesItAgain() {
            var listener = listener(scm);
            var dismissed = new ScmDomainEvent.ReviewDismissed(dismissedReview(closedAt), webhook());
            // GitLab reuses the review of an approver: a renewed approval, withdrawn again, is a second dismissal.
            var dismissedAgain =
                    new ScmDomainEvent.ReviewDismissed(dismissedReview(closedAt.plusSeconds(3600)), webhook());

            for (var event : List.of(dismissed, dismissed, dismissedAgain, dismissedAgain)) {
                inTransaction(() -> listener.onReviewDismissed(event));
            }

            assertThat(rows(ActivityEventType.REVIEW_DISMISSED, 305L)).isEqualTo(2);
        }

        @Test
        void shouldRecordARedeliveredResolutionOnceAndAResolutionAfterAReopenAgain() {
            var threads = mock(ActivityScmFacts.class);
            var listener = listener(threads);
            var pullRequest = new PullRequest();
            pullRequest.setId(54L);
            pullRequest.setAuthor(testUser);
            pullRequest.setRepository(testRepository);
            var thread = new PullRequestReviewThread();
            thread.setId(307L);
            thread.setState(PullRequestReviewThread.State.RESOLVED);
            thread.setResolvedBy(testUser);
            thread.setPullRequest(pullRequest);
            doReturn(Optional.of(new ActivityScmFacts.ThreadFacts(
                            testRepository.getId(), testUser.getId(), testUser.getId())))
                    .when(threads)
                    .reviewThread(307L);

            for (var resolvedAt : List.of(closedAt, closedAt, closedAt.plusSeconds(600))) {
                thread.setResolvedAt(resolvedAt);
                var resolved = new ScmDomainEvent.ReviewThreadResolved(
                        ScmEventPayload.ReviewThreadData.from(thread).orElseThrow(), webhook());
                inTransaction(() -> listener.onReviewThreadResolved(resolved));
            }

            assertThat(rows(ActivityEventType.REVIEW_THREAD_RESOLVED, 307L)).isEqualTo(2);
        }

        private ScmEventPayload.ReviewData dismissedReview(Instant dismissedAt) {
            return new ScmEventPayload.ReviewData(
                    305L,
                    "Looks good",
                    PullRequestReview.State.APPROVED,
                    true,
                    null,
                    testUser.getId(),
                    true,
                    51L,
                    closedAt.minusSeconds(3600),
                    dismissedAt,
                    testRepository.getId());
        }

        private ScmDomainEvent.CommentUpdated commentEdit(Instant at, String body) {
            var comment = new ScmEventPayload.CommentData(
                    303L, body, null, testUser.getId(), at.minusSeconds(600), at, 52L, testRepository.getId());
            return new ScmDomainEvent.CommentUpdated(comment, 52L, Set.of("body"), webhook());
        }

        /** Runs the call in a transaction, as the listener runs in the transaction of the change. */
        private void inTransaction(Runnable call) {
            new TransactionTemplate(transactionManager).executeWithoutResult(ignored -> call.run());
        }

        /** The real listener, called in this thread: what it records is what an event records in production. */
        private ActivityEventListener listener(ActivityScmFacts facts) {
            return new ActivityEventListener(activityEventService, facts);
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
            return recorded().stream()
                    .filter(row -> row.getEventType() == type && row.getTargetId() == targetId)
                    .count();
        }
    }

    @Nested
    class WorkspaceValidation {

        @Test
        void returnsFalseForNonExistentWorkspace() {
            long targetId = Unique.id();

            boolean result = activityEventService.record(
                    Long.MAX_VALUE, // Non-existent workspace ID
                    ActivityEventType.PULL_REQUEST_OPENED,
                    Instant.now(),
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    targetId);

            assertThat(result).isFalse();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM activity_event WHERE target_id = ?", Long.class, targetId))
                    .isZero();
        }
    }

    @Nested
    class EventKeyGeneration {

        @Test
        void generatesCorrectEventKey() {
            Instant occurredAt = Instant.parse("2024-01-15T10:30:00.000Z");

            activityEventService.record(
                    testWorkspace.getId(),
                    ActivityEventType.PULL_REQUEST_OPENED,
                    occurredAt,
                    testUser.getId(),
                    testRepository.getId(),
                    ActivityTargetType.PULL_REQUEST,
                    42L);

            List<ActivityEvent> events = recorded();
            assertThat(events).hasSize(1);

            String expectedKey = String.format("pull_request.opened:42:%d", occurredAt.toEpochMilli());
            assertThat(events.get(0).getEventKey()).isEqualTo(expectedKey);
        }
    }
}
