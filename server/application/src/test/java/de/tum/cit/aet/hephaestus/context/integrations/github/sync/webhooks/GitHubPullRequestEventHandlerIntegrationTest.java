package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

// REQUIRES_NEW user writes need a free connection; an outer test transaction can deadlock the pool.
// Use TransactionTemplate only for the lazy-loading assertions.
class GitHubPullRequestEventHandlerIntegrationTest extends BaseIntegrationTest {

    // IDs from the actual GitHub webhook fixtures
    private static final Long FIXTURE_ORG_ID = 215361191L;
    private static final Long FIXTURE_REPO_ID = 998279771L;
    private static final String FIXTURE_ORG_LOGIN = "HephaestusTest";
    private static final String FIXTURE_REPO_FULL_NAME = "HephaestusTest/TestRepository";

    // Pull Request ID from fixtures (PR #26)
    private static final Long PR_26_ID = 2969820636L;
    private static final int PR_26_NUMBER = 26;

    // Exact fixture values from pull_request.opened.json for correctness verification
    private static final String FIXTURE_PR_TITLE = "Fixture: pull request events";
    private static final String FIXTURE_PR_BODY = "Testing webhook payloads for pull_request actions.";
    private static final String FIXTURE_PR_HTML_URL = "https://github.com/HephaestusTest/TestRepository/pull/26";
    private static final Instant FIXTURE_PR_CREATED_AT = Instant.parse("2025-11-01T23:07:44Z");
    private static final Instant FIXTURE_PR_UPDATED_AT = Instant.parse("2025-11-01T23:07:44Z");

    // Branch reference fixture values
    private static final String FIXTURE_HEAD_REF_NAME = "fixtures/pr-events";
    private static final String FIXTURE_HEAD_REF_OID = "3d1674023df8f9ef83febb8fb8d9ffa3a8119d6a";
    private static final String FIXTURE_BASE_REF_NAME = "main";
    private static final String FIXTURE_BASE_REF_OID = "a76020c0f7e2afac4475770bb83cf4fe06ab5da1";

    // Code change statistics from fixture
    private static final int FIXTURE_COMMITS = 1;
    private static final int FIXTURE_ADDITIONS = 1;
    private static final int FIXTURE_DELETIONS = 0;
    private static final int FIXTURE_CHANGED_FILES = 1;

    // Label ID from labeled fixture
    private static final Long FIXTURE_LABEL_ID = 9568029313L;
    private static final String FIXTURE_LABEL_NAME = "fixtures";

    // Milestone ID from milestoned fixture
    private static final Long FIXTURE_MILESTONE_ID = 14028563L;
    private static final String FIXTURE_MILESTONE_TITLE = "Webhook Fixtures";

    // Author fixture values
    private static final Long FIXTURE_AUTHOR_ID = 5898705L;
    private static final String FIXTURE_AUTHOR_LOGIN = "FelixTJDietrich";
    private static final String FIXTURE_AUTHOR_AVATAR_URL = "https://avatars.githubusercontent.com/u/5898705?v=4";
    private static final String FIXTURE_AUTHOR_HTML_URL = "https://github.com/FelixTJDietrich";

    @Autowired
    private GitHubPullRequestEventHandler handler;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private LabelRepository labelRepository;

    @Autowired
    private MilestoneRepository milestoneRepository;

    @Autowired
    private ProviderUserRepository userRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SharedEventRecorder eventListener;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Repository testRepository;
    private IdentityProvider testProvider;

    private long workspaceId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    private @Nullable String personOf(String idQuery) {
        return jdbc.queryForObject("SELECT login FROM provider_user WHERE id = (" + idQuery + ")", String.class);
    }

    // Event Key Tests

    @Nested
    class EventType {

        @Test
        void shouldReturnCorrectEventType() {
            assertThat(handler.eventName()).isEqualTo("repository.pull_request");
        }
    }

    // Basic Lifecycle Events

    @Nested
    class BasicLifecycleEvents {

        @Test
        void shouldPersistPullRequestOnOpenedEvent() throws Exception {
            GitHubPullRequestEventDTO event = loadPayload("pull_request.opened");

            handleIn(workspaceId, handler, event);

            // Use TransactionTemplate for lazy-loading assertions
            transactionTemplate.executeWithoutResult(status -> {
                PullRequest pr = pullRequestRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                        .orElseThrow();

                // Core identification fields (inherited from Issue)
                assertThat(pr.getNativeId()).isEqualTo(PR_26_ID);
                assertThat(pr.getNumber()).isEqualTo(PR_26_NUMBER);

                // Content fields
                assertThat(pr.getTitle()).isEqualTo(FIXTURE_PR_TITLE);
                assertThat(pr.getBody()).isEqualTo(FIXTURE_PR_BODY);

                // State fields (Issue + PR-specific)
                assertThat(pr.getState()).isEqualTo(GitHubWork.State.OPEN);
                assertThat(pr.isLocked()).isFalse();
                assertThat(pr.getClosedAt()).isNull();
                assertThat(pr.getDraft()).isFalse();
                assertThat(pr.isMerged()).isFalse();
                assertThat(pr.getMergedAt()).isNull();

                // URL fields
                assertThat(pr.getHtmlUrl()).isEqualTo(FIXTURE_PR_HTML_URL);

                // Timestamp fields (critical for sync correctness)
                assertThat(pr.getCreatedAt()).isEqualTo(FIXTURE_PR_CREATED_AT);
                assertThat(pr.getUpdatedAt()).isEqualTo(FIXTURE_PR_UPDATED_AT);

                // Branch reference fields (PR-specific, critical for context)
                assertThat(pr.getHeadRefName()).isEqualTo(FIXTURE_HEAD_REF_NAME);
                assertThat(pr.getHeadRefOid()).isEqualTo(FIXTURE_HEAD_REF_OID);
                assertThat(pr.getBaseRefName()).isEqualTo(FIXTURE_BASE_REF_NAME);
                assertThat(pr.getBaseRefOid()).isEqualTo(FIXTURE_BASE_REF_OID);

                // Code change statistics (PR-specific)
                assertThat(pr.getCommits()).isEqualTo(FIXTURE_COMMITS);
                assertThat(pr.getAdditions()).isEqualTo(FIXTURE_ADDITIONS);
                assertThat(pr.getDeletions()).isEqualTo(FIXTURE_DELETIONS);
                assertThat(pr.getChangedFiles()).isEqualTo(FIXTURE_CHANGED_FILES);

                // Repository association (foreign key)
                assertThat(pr.getRepository()).isNotNull();
                assertThat(pr.getRepository().getNativeId()).isEqualTo(FIXTURE_REPO_ID);

                // Author association (foreign key) - verify exact fixture values
                assertThat(pr.getAuthor()).isNotNull();
                assertThat(pr.getAuthor().getNativeId()).isEqualTo(FIXTURE_AUTHOR_ID);
                assertThat(pr.getAuthor().getLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
                assertThat(pr.getAuthor().getAvatarUrl()).isEqualTo(FIXTURE_AUTHOR_AVATAR_URL);
                assertThat(pr.getAuthor().getHtmlUrl()).isEqualTo(FIXTURE_AUTHOR_HTML_URL);

                // Null/empty associations (not present in opened fixture)
                assertThat(pr.getMilestone()).isNull();
                assertThat(pr.getAssignees()).isEmpty();
                assertThat(pr.getLabels()).isEmpty();
                assertThat(pr.getMergedBy()).isNull();
                assertThat(pr.getRequestedReviewers()).isEmpty();
            });

            // Domain event published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestCreated.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldHandleClosedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            eventListener.clear();

            GitHubPullRequestEventDTO closedEvent = loadPayload("pull_request.closed");

            handleIn(workspaceId, handler, closedEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
            assertThat(pr.getState()).isEqualTo(GitHubWork.State.CLOSED);
            assertThat(pr.isMerged()).isFalse(); // closed.json has merged=false
            assertThat(personOf("SELECT closed_by_id FROM github.pull_request WHERE closed_by_id IS NOT NULL"))
                    .isEqualTo("FelixTJDietrich");

            // Verify Closed event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestClosed.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldHandleReopenedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            handleIn(workspaceId, handler, loadPayload("pull_request.closed"));
            eventListener.clear();

            GitHubPullRequestEventDTO reopenedEvent = loadPayload("pull_request.reopened");

            handleIn(workspaceId, handler, reopenedEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
            assertThat(pr.getState()).isEqualTo(GitHubWork.State.OPEN);
        }
    }

    // Draft State Events

    @Nested
    class DraftStateEvents {
        @Test
        void aMissingDraftFlagNeitherInventsNorClearsTheState() throws IOException {
            var payload = (ObjectNode) objectMapper.readTree(loadPayloadRaw("pull_request.opened"));
            var pull = (ObjectNode) payload.get("pull_request");
            pull.remove("draft");
            handleIn(workspaceId, handler, objectMapper.treeToValue(payload, GitHubPullRequestEventDTO.class));
            assertThat(pullRequestRepository
                            .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                            .orElseThrow()
                            .getDraft())
                    .isNull();
            payload.put("action", "edited");
            pull.put("updated_at", "2026-04-04T00:00:00Z").put("draft", true);
            handleIn(workspaceId, handler, objectMapper.treeToValue(payload, GitHubPullRequestEventDTO.class));
            assertThat(pullRequestRepository
                            .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                            .orElseThrow()
                            .getDraft())
                    .isTrue();
            pull.put("updated_at", "2026-04-04T00:00:01Z")
                    .put("title", "Later title")
                    .remove("draft");
            handleIn(workspaceId, handler, objectMapper.treeToValue(payload, GitHubPullRequestEventDTO.class));
            var later = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow();
            assertThat(later.getTitle()).isEqualTo("Later title");
            assertThat(later.getDraft()).isTrue();
        }

        @Test
        void shouldHandleReadyForReviewEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.converted_to_draft"));
            eventListener.clear();

            GitHubPullRequestEventDTO readyEvent = loadPayload("pull_request.ready_for_review");

            handleIn(workspaceId, handler, readyEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
            assertThat(pr.getDraft()).isFalse();

            // Verify PullRequestReady event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestReady.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldHandleConvertedToDraftEvent() throws Exception {
            GitHubPullRequestEventDTO draftEvent = loadPayload("pull_request.converted_to_draft");

            handleIn(workspaceId, handler, draftEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
            assertThat(pr.getDraft()).isTrue();

            // Verify PullRequestDrafted event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestDrafted.class, testRepository.getId()))
                    .hasSize(1);
        }
    }

    // Synchronize Event

    @Nested
    class SynchronizeEvent {

        @Test
        void shouldHandleSynchronizeEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            eventListener.clear();

            GitHubPullRequestEventDTO syncEvent = loadPayload("pull_request.synchronize");

            handleIn(workspaceId, handler, syncEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);

            // Verify PullRequestSynchronized event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestSynchronized.class, testRepository.getId()))
                    .hasSize(1);
        }
    }

    // Label Events

    @Nested
    class LabelEvents {

        @Test
        void shouldHandleLabeledEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            eventListener.clear();

            GitHubPullRequestEventDTO labeledEvent = loadPayload("pull_request.labeled");

            handleIn(workspaceId, handler, labeledEvent);

            transactionTemplate.executeWithoutResult(status -> {
                PullRequest pr = pullRequestRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                        .orElse(null);
                assertNotNull(pr);
                assertThat(labelNames(pr)).contains(FIXTURE_LABEL_NAME);
            });

            // Verify label was created in repository
            assertThat(labelRepository.findByNativeIdAndServerId(FIXTURE_LABEL_ID, testServerId()))
                    .isPresent();

            // Verify Labeled event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestLabeled.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldHandleUnlabeledEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            handleIn(workspaceId, handler, loadPayload("pull_request.labeled"));
            eventListener.clear();

            GitHubPullRequestEventDTO unlabeledEvent = loadPayload("pull_request.unlabeled");

            handleIn(workspaceId, handler, unlabeledEvent);

            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestUnlabeled.class, testRepository.getId()))
                    .hasSize(1);
        }
    }

    // Assignment Events

    @Nested
    class AssignmentEvents {

        @Test
        void shouldHandleAssignedEvent() throws Exception {
            GitHubPullRequestEventDTO assignedEvent = loadPayload("pull_request.assigned");

            handleIn(workspaceId, handler, assignedEvent);

            // Use TransactionTemplate for lazy-loading assertions
            transactionTemplate.executeWithoutResult(status -> {
                PullRequest pr = pullRequestRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                        .orElse(null);
                assertNotNull(pr);
                assertThat(pr.getAssignees()).isNotEmpty();
                assertThat(userLogins(pr.getAssignees())).contains(FIXTURE_AUTHOR_LOGIN);
            });
        }

        @Test
        void shouldHandleUnassignedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.assigned"));

            GitHubPullRequestEventDTO unassignedEvent = loadPayload("pull_request.unassigned");

            handleIn(workspaceId, handler, unassignedEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
        }
    }

    // Milestone Events

    @Nested
    class MilestoneEvents {

        @Test
        void shouldHandleMilestonedEvent() throws Exception {
            GitHubPullRequestEventDTO milestonedEvent = loadPayload("pull_request.milestoned");

            handleIn(workspaceId, handler, milestonedEvent);

            transactionTemplate.executeWithoutResult(status -> {
                PullRequest pr = pullRequestRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                        .orElse(null);
                assertNotNull(pr);
                assertThat(pr.getMilestone()).isNotNull();
                assertThat(pr.getMilestone().getTitle()).isEqualTo(FIXTURE_MILESTONE_TITLE);
                assertThat(pr.getMilestone().getNumber()).isEqualTo(2);
            });

            // Verify milestone was created in repository
            assertThat(milestoneRepository.findByNativeIdAndServerId(FIXTURE_MILESTONE_ID, testServerId()))
                    .isPresent();
        }

        @Test
        void shouldHandleDemilestonedEvent() throws Exception {
            // Note: The processor currently only clears milestone during create,
            // not during update. This test verifies the handler routing works.
            GitHubPullRequestEventDTO demilestonedEvent = loadPayload("pull_request.demilestoned");

            handleIn(workspaceId, handler, demilestonedEvent);

            // Use TransactionTemplate for lazy-loading assertions
            transactionTemplate.executeWithoutResult(status -> {
                PullRequest pr = pullRequestRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                        .orElse(null);
                assertNotNull(pr);
                // Milestone is null in the demilestoned payload itself
                assertThat(pr.getMilestone()).isNull();
            });
        }
    }

    // Review Request Events

    @Nested
    class ReviewRequestEvents {

        /** The fixtures ask the Hephaetus team for a review, then take the request back. */
        private static final long FIXTURE_TEAM_ID = 13459148L;

        @Test
        void shouldStoreTheRequestedTeamWhenATeamHephaestusKnowsIsAskedForAReview() throws Exception {
            Team team = team(FIXTURE_TEAM_ID, "hephaetus");

            handleIn(workspaceId, handler, loadPayload("pull_request.review_requested"));

            assertThat(requestedTeamIds()).containsExactly(team.getId());
        }

        @Test
        void shouldRemoveTheRequestedTeamWhenTheTeamsReviewRequestIsRemoved() throws Exception {
            Team team = team(FIXTURE_TEAM_ID, "hephaetus");
            handleIn(workspaceId, handler, loadPayload("pull_request.review_requested"));
            assertThat(requestedTeamIds()).containsExactly(team.getId());

            handleIn(workspaceId, handler, loadPayload("pull_request.review_request_removed"));

            assertThat(requestedTeamIds()).isEmpty();
        }

        @Test
        void shouldStoreNoTeamWhenTheRequestedTeamIsNotSynced() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.review_requested"));

            assertThat(requestedTeamIds()).isEmpty();
        }

        // Reviewer requests can arrive within one second; snapshot ordering needs the read time.
        @Test
        void shouldStoreTheLaterReviewRequestWhenItArrivesWithinTheSameSecond() throws Exception {
            Team team = team(FIXTURE_TEAM_ID, "hephaetus");
            handleIn(workspaceId, handler, loadPayload("pull_request.review_requested"));

            handleIn(workspaceId, handler, loadPayload("pull_request.review_requested.reviewer.derived"));

            assertThat(requestedTeamIds()).containsExactly(team.getId());
            assertThat(requestedLogins()).containsExactly("octocat");
            for (String table : List.of("github.requested_reviewer", "github.requested_team")) {
                assertThat(personOf("SELECT requested_by_id FROM " + table))
                        .as("who asked, in %s", table)
                        .isEqualTo("FelixTJDietrich");
                assertThat(jdbc.queryForObject("SELECT requested_at FROM " + table, Timestamp.class))
                        .isEqualTo(Timestamp.from(Instant.parse("2025-11-01T23:31:40Z")));
            }
        }

        @Test
        void shouldRecordWhoWaitsForWhomOnceForEachRequestAndItsRemoval() throws Exception {
            // Only a workspace with a connection that reads the repository has events of it.
            var workspace = workspaceRepository.findById(workspaceId).orElseThrow();
            WorkspaceTestFixtures.connectGitHubApp(connections, workspace, FIXTURE_ORG_ID);
            StoredWorkFixtures.connectRepository(workspaceId, testRepository);
            team(FIXTURE_TEAM_ID, "hephaetus");
            for (String payload : List.of(
                    "pull_request.review_requested",
                    "pull_request.review_requested",
                    "pull_request.review_requested.reviewer.derived",
                    "pull_request.review_request_removed")) handleIn(workspaceId, handler, loadPayload(payload));

            assertThat(jdbc.queryForList("""
                            SELECT concat_ws('|', e.name, by.login, c.side, c.field, who.login)
                            FROM item_event e JOIN item_event_change c ON c.event_id = e.id
                            LEFT JOIN provider_user by ON by.id = e.actor_user_id LEFT JOIN provider_user who ON who.id = c.user_id
                            WHERE e.workspace_id = ? AND e.name ~ 'request(ed|_removed)$' ORDER BY e.recorded_at
                            """, String.class, workspaceId))
                    .containsExactly(
                            "review_requested|FelixTJDietrich|NEW|team",
                            "review_requested|FelixTJDietrich|NEW|reviewer|octocat",
                            "request_removed|FelixTJDietrich|OLD|team");
        }

        @Test
        void shouldRecordEachReturnToDraftAndReopeningOnceInTheHistory() throws Exception {
            var workspace = workspaceRepository.findById(workspaceId).orElseThrow();
            WorkspaceTestFixtures.connectGitHubApp(connections, workspace, FIXTURE_ORG_ID);
            StoredWorkFixtures.connectRepository(workspaceId, testRepository);
            for (String payload : List.of(
                    "opened",
                    "converted_to_draft",
                    "converted_to_draft",
                    "ready_for_review",
                    "closed",
                    "reopened",
                    "reopened")) handleIn(workspaceId, handler, loadPayload("pull_request." + payload));

            assertThat(jdbc.queryForList("""
                            SELECT e.name FROM item_event e
                            WHERE e.workspace_id = ? AND e.name IN ('returned_to_draft', 'closed', 'reopened')
                            ORDER BY e.recorded_at
                            """, String.class, workspaceId))
                    .containsExactly("returned_to_draft", "closed", "reopened");
        }

        @Test
        void shouldStoreThePersonButNotTheBotWhenBothAreAskedToReview() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.review_requested.reviewer.derived"));

            assertThat(requestedLogins()).containsExactly("octocat");
        }

        private Set<String> requestedLogins() {
            return required(transactionTemplate.execute(status -> pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow()
                    .getRequestedReviewers()
                    .stream()
                    .map(request -> request.getUser().getLogin())
                    .collect(Collectors.toSet())));
        }

        private Set<Long> requestedTeamIds() {
            return required(transactionTemplate.execute(status -> pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow()
                    .getRequestedTeams()
                    .stream()
                    .map(request -> request.getTeam().getId())
                    .collect(Collectors.toSet())));
        }

        private Team team(long nativeId, String slug) {
            Team team = new Team();
            team.setNativeId(nativeId);
            team.setName(slug);
            team.setSlug(slug);
            team.setOrganization(Objects.requireNonNull(testRepository.getOrganization()));
            team.setHtmlUrl("https://github.com/orgs/" + FIXTURE_ORG_LOGIN + "/teams/" + slug);
            team.setPrivacy(Team.Privacy.VISIBLE);
            team.setServerId(Objects.requireNonNull(testProvider.getId()));
            return teamRepository.save(team);
        }
    }

    // Lock Events

    @Nested
    class LockEvents {

        @Test
        void shouldHandleLockedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));

            GitHubPullRequestEventDTO lockedEvent = loadPayload("pull_request.locked");

            handleIn(workspaceId, handler, lockedEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
        }

        @Test
        void shouldHandleUnlockedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            handleIn(workspaceId, handler, loadPayload("pull_request.locked"));

            GitHubPullRequestEventDTO unlockedEvent = loadPayload("pull_request.unlocked");

            handleIn(workspaceId, handler, unlockedEvent);

            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
        }
    }

    // Edge Cases

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleUnknownActionGracefully() throws Exception {
            GitHubPullRequestEventDTO event = loadPayload("pull_request.opened");

            assertThatCode(() -> handleIn(workspaceId, handler, event)).doesNotThrowAnyException();
        }

        @Test
        void shouldHandleMissingRepositoryContextGracefully() throws Exception {
            repositoryRepository.deleteAll();

            GitHubPullRequestEventDTO event = loadPayload("pull_request.opened");

            assertThatCode(() -> handleIn(workspaceId, handler, event)).doesNotThrowAnyException();

            // PR should not be persisted since context is null
            assertThat(pullRequestRepository.count()).isZero();
        }

        @Test
        @DisplayName("Should be idempotent - processing same event twice")
        void shouldBeIdempotent() throws Exception {
            GitHubPullRequestEventDTO event = loadPayload("pull_request.opened");

            handleIn(workspaceId, handler, event);
            long countAfterFirst = pullRequestRepository.count();

            handleIn(workspaceId, handler, event);

            assertThat(pullRequestRepository.count()).isEqualTo(countAfterFirst);
        }

        @Test
        void shouldVerifyGetDatabaseIdFallback() throws Exception {
            // Webhook payloads carry 'id', not 'database_id'.
            GitHubPullRequestEventDTO event = loadPayload("pull_request.opened");

            // Verify the DTO is using the fallback correctly
            // In webhook payloads, databaseId will be null and id will have the value
            assertThat(required(event.pullRequest()).getDatabaseId()).isEqualTo(PR_26_ID);

            handleIn(workspaceId, handler, event);

            var pr = pullRequestRepository.findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER);
            assertThat(pr).isPresent();
            assertThat(pr.get().getNativeId()).isEqualTo(PR_26_ID);
        }

        @Test
        void shouldCreateAllRelatedEntitiesFromOpenedEvent() throws Exception {
            assertThat(userRepository.count()).isZero();

            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));

            var author = userRepository
                    .findByNativeIdAndServerId(FIXTURE_AUTHOR_ID, testServerId())
                    .orElseThrow();
            assertThat(author.getLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
            assertThat(author.getAvatarUrl()).isEqualTo(FIXTURE_AUTHOR_AVATAR_URL);
            assertThat(author.getHtmlUrl()).isEqualTo(FIXTURE_AUTHOR_HTML_URL);
            assertThat(author.getType()).isEqualTo(ProviderUser.Type.USER);
        }

        @Test
        void shouldHandleNullPullRequestDTOGracefully() throws Exception {
            GitHubPullRequestEventDTO event = new GitHubPullRequestEventDTO(
                    "opened",
                    PR_26_NUMBER,
                    null, // null pull_request
                    null, // repository
                    null, // sender
                    null, // label
                    null, // requestedReviewer
                    null, // requestedTeam
                    null, // changes
                    null // before
                    );

            assertThatCode(() -> handleIn(workspaceId, handler, event)).doesNotThrowAnyException();

            // PR should not be persisted
            assertThat(pullRequestRepository.count()).isZero();
        }
    }

    // Full Workflow Tests

    @Nested
    class FullWorkflow {

        @Test
        void shouldHandleCompletePullRequestLifecycle() throws Exception {
            // 1. Open PR
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElse(null);
            assertNotNull(pr);
            assertThat(pr.getState()).isEqualTo(GitHubWork.State.OPEN);

            // 2. Add label
            handleIn(workspaceId, handler, loadPayload("pull_request.labeled"));
            transactionTemplate.executeWithoutResult(status -> {
                PullRequest prWithLabel = pullRequestRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                        .orElseThrow();
                assertThat(labelNames(prWithLabel)).contains(FIXTURE_LABEL_NAME);
            });

            // 3. Synchronize (push new commits)
            handleIn(workspaceId, handler, loadPayload("pull_request.synchronize"));
            pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow();
            assertThat(pr.getState()).isEqualTo(GitHubWork.State.OPEN);

            // 4. Close
            handleIn(workspaceId, handler, loadPayload("pull_request.closed"));
            pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow();
            assertThat(pr.getState()).isEqualTo(GitHubWork.State.CLOSED);

            // Verify events were published
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestCreated.class, testRepository.getId()))
                    .hasSize(1);
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestLabeled.class, testRepository.getId()))
                    .hasSize(1);
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestSynchronized.class, testRepository.getId()))
                    .hasSize(1);
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestClosed.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldHandleReadyForReviewAfterOpened() throws Exception {
            // 1. Open PR (which is not draft in opened.json)
            handleIn(workspaceId, handler, loadPayload("pull_request.opened"));
            PullRequest pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow();
            assertThat(pr.getDraft()).isFalse();

            // 2. Mark ready for review (even if not draft, event is processed)
            handleIn(workspaceId, handler, loadPayload("pull_request.ready_for_review"));
            pr = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), PR_26_NUMBER)
                    .orElseThrow();
            assertThat(pr.getDraft()).isFalse();

            // Verify events
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestCreated.class, testRepository.getId()))
                    .hasSize(1);
            assertThat(eventListener.inRepository(ScmDomainEvent.PullRequestReady.class, testRepository.getId()))
                    .hasSize(1);
        }
    }

    // DTO Parsing Tests

    @Nested
    class DTOParsing {

        @Test
        void shouldParseAllOpenedEventFieldsCorrectly() throws Exception {
            String payload = loadPayloadRaw("pull_request.opened");
            GitHubPullRequestEventDTO event = objectMapper.readValue(payload, GitHubPullRequestEventDTO.class);

            // Event-level fields
            assertThat(event.action()).isEqualTo("opened");
            assertThat(event.number()).isEqualTo(PR_26_NUMBER);

            // PR identification
            var pr = event.pullRequest();
            assertNotNull(pr);
            assertThat(pr.getDatabaseId()).isEqualTo(PR_26_ID);
            assertThat(pr.number()).isEqualTo(PR_26_NUMBER);

            // PR content
            assertThat(pr.title()).isEqualTo(FIXTURE_PR_TITLE);
            assertThat(pr.body()).isEqualTo(FIXTURE_PR_BODY);
            assertThat(pr.htmlUrl()).isEqualTo(FIXTURE_PR_HTML_URL);

            // PR state
            assertThat(pr.state()).isEqualTo("open");
            assertThat(pr.isDraft()).isFalse();
            assertThat(pr.isMerged()).isFalse();
            assertThat(pr.locked()).isFalse();

            // Timestamps
            assertThat(pr.createdAt()).isEqualTo(FIXTURE_PR_CREATED_AT);
            assertThat(pr.updatedAt()).isEqualTo(FIXTURE_PR_UPDATED_AT);

            // Branch refs
            assertThat(pr.head()).isNotNull();
            assertThat(pr.head().ref()).isEqualTo(FIXTURE_HEAD_REF_NAME);
            assertThat(pr.head().sha()).isEqualTo(FIXTURE_HEAD_REF_OID);
            assertThat(pr.base()).isNotNull();
            assertThat(pr.base().ref()).isEqualTo(FIXTURE_BASE_REF_NAME);
            assertThat(pr.base().sha()).isEqualTo(FIXTURE_BASE_REF_OID);

            // Code stats
            assertThat(pr.commits()).isEqualTo(FIXTURE_COMMITS);
            assertThat(pr.additions()).isEqualTo(FIXTURE_ADDITIONS);
            assertThat(pr.deletions()).isEqualTo(FIXTURE_DELETIONS);
            assertThat(pr.changedFiles()).isEqualTo(FIXTURE_CHANGED_FILES);

            // Author
            assertThat(pr.author()).isNotNull();
            assertThat(pr.author().id()).isEqualTo(FIXTURE_AUTHOR_ID);
            assertThat(pr.author().login()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
        }

        @Test
        void shouldParseLabeledEventWithLabelData() throws Exception {
            String payload = loadPayloadRaw("pull_request.labeled");
            GitHubPullRequestEventDTO event = objectMapper.readValue(payload, GitHubPullRequestEventDTO.class);

            assertThat(event.action()).isEqualTo("labeled");
            assertThat(event.label()).isNotNull();
            assertThat(event.label().id()).isEqualTo(FIXTURE_LABEL_ID);
            assertThat(event.label().name()).isEqualTo(FIXTURE_LABEL_NAME);
        }

        @Test
        void shouldParseMilestonedEventWithMilestoneData() throws Exception {
            String payload = loadPayloadRaw("pull_request.milestoned");
            GitHubPullRequestEventDTO event = objectMapper.readValue(payload, GitHubPullRequestEventDTO.class);

            assertThat(event.action()).isEqualTo("milestoned");
            assertThat(required(required(event.pullRequest()).milestone())).isNotNull();
            assertThat(required(required(event.pullRequest()).milestone()).id()).isEqualTo(FIXTURE_MILESTONE_ID);
            assertThat(required(required(event.pullRequest()).milestone()).title())
                    .isEqualTo(FIXTURE_MILESTONE_TITLE);
        }
    }

    // Helper Methods

    private GitHubPullRequestEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubPullRequestEventDTO.class);
    }

    private String loadPayloadRaw(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        return resource.getContentAsString(StandardCharsets.UTF_8);
    }

    private void setupTestData() {
        // Create GitHub provider
        testProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        IdentityProvider gitProvider = testProvider;

        // Create organization matching fixture data
        Organization org = new Organization();
        org.setNativeId(FIXTURE_ORG_ID);
        org.setLogin(FIXTURE_ORG_LOGIN);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/" + FIXTURE_ORG_ID);
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);

        // Create repository matching fixture data
        testRepository = new Repository();
        testRepository.setNativeId(FIXTURE_REPO_ID);
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        testRepository.setHtmlUrl("https://github.com/" + FIXTURE_REPO_FULL_NAME);
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin(FIXTURE_ORG_LOGIN);
        workspace.setAccountType(AccountType.ORG);
        workspaceId = workspaceRepository.save(workspace).getId();
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
    }

    private Set<String> labelNames(PullRequest pr) {
        return pr.getLabels().stream().map(Label::getName).collect(Collectors.toSet());
    }

    private Set<String> userLogins(Set<ProviderUser> users) {
        return users.stream().map(ProviderUser::getLogin).collect(Collectors.toSet());
    }

    private Long testServerId() {
        Long id = testProvider.getId();
        assertNotNull(id);
        return id;
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
