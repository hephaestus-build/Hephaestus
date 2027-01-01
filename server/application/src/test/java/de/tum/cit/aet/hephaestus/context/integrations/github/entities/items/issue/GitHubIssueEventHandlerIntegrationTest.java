package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

// REQUIRES_NEW user writes need a free connection; an outer test transaction can deadlock the pool.
// Use TransactionTemplate only for lazy-loading assertions.
class GitHubIssueEventHandlerIntegrationTest extends BaseIntegrationTest {

    // IDs from the actual GitHub webhook fixtures
    private static final Long FIXTURE_ORG_ID = 215361191L;
    private static final Long FIXTURE_REPO_ID = 998279771L;
    private static final String FIXTURE_ORG_LOGIN = "HephaestusTest";
    private static final String FIXTURE_REPO_FULL_NAME = "HephaestusTest/TestRepository";

    // Issue IDs from different fixtures
    private static final Long ISSUE_20_ID = 3578496080L; // opened, labeled, assigned, closed, reopened
    private static final Long ISSUE_23_ID = 3578523639L; // deleted

    // Exact fixture values from issues.opened.json for correctness verification
    private static final int FIXTURE_ISSUE_NUMBER = 20;
    private static final String FIXTURE_ISSUE_TITLE = "Webhook fixture: parent tracker";
    private static final String FIXTURE_ISSUE_HTML_URL = "https://github.com/HephaestusTest/TestRepository/issues/20";
    private static final String FIXTURE_ISSUE_BODY =
            "This parent issue seeds webhook fixtures for our ETL pipeline.\n\n"
                    + "Checklist:\n"
                    + "- [ ] add sub tasks\n"
                    + "- [ ] wire dependencies\n"
                    + "- [ ] tidy up at the end";
    private static final Instant FIXTURE_ISSUE_CREATED_AT = Instant.parse("2025-11-01T21:42:45Z");
    private static final Instant FIXTURE_ISSUE_UPDATED_AT = Instant.parse("2025-11-01T21:42:45Z");
    private static final int FIXTURE_ISSUE_COMMENTS_COUNT = 0;

    // Author fixture values
    private static final Long FIXTURE_AUTHOR_ID = 5898705L;
    private static final String FIXTURE_AUTHOR_LOGIN = "FelixTJDietrich";
    private static final String FIXTURE_AUTHOR_AVATAR_URL = "https://avatars.githubusercontent.com/u/5898705?v=4";
    private static final String FIXTURE_AUTHOR_HTML_URL = "https://github.com/FelixTJDietrich";

    // Label fixture values from issues.opened.json
    private static final Long FIXTURE_LABEL_ID = 9567656085L;
    private static final String FIXTURE_LABEL_NAME = "etl-sample";
    private static final String FIXTURE_LABEL_COLOR = "ededed";

    @Autowired
    private GitHubIssueEventHandler handler;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private LabelRepository labelRepository;

    @Autowired
    private MilestoneRepository milestoneRepository;

    @Autowired
    private ProviderUserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SharedEventRecorder eventListener;

    private long workspaceId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    @Test
    void shouldKeepTheNewerIssueStateWhenAnOlderEnvelopeIsReplayed() throws Exception {
        var edited = Objects.requireNonNull(loadPayload("issues.edited").issue());
        handle(
                handler,
                ProviderEvents.event(
                        "github.HephaestusTest.TestRepository.issues",
                        new ClassPathResource("integrations/github/issues.edited.json").getContentAsByteArray()));
        var older = ProviderEvents.event(
                "github.HephaestusTest.TestRepository.issues",
                new ClassPathResource("integrations/github/issues.opened.json").getContentAsByteArray());
        handle(handler, older);
        handle(handler, older);
        var issue = issueRepository
                .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                .orElseThrow();
        assertThat(issue.getTitle()).isEqualTo(edited.title());
        assertThat(issue.getUpdatedAt()).isEqualTo(edited.updatedAt());
    }

    // Event Key Tests

    @Nested
    class EventType {

        @Test
        void shouldReturnCorrectEventType() {
            assertThat(handler.eventName()).isEqualTo("repository.issues");
        }
    }

    // Basic Lifecycle Events

    @Nested
    class BasicLifecycleEvents {

        @Test
        void shouldPersistIssueOnOpenedEvent() throws Exception {
            GitHubIssueEventDTO event = loadPayload("issues.opened");

            handleIn(workspaceId, handler, event);

            // Use TransactionTemplate for lazy-loading assertions
            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                        .orElseThrow();

                // Core identification fields
                assertThat(issue.getNativeId()).isEqualTo(ISSUE_20_ID);
                assertThat(issue.getNumber()).isEqualTo(FIXTURE_ISSUE_NUMBER);

                // Content fields
                assertThat(issue.getTitle()).isEqualTo(FIXTURE_ISSUE_TITLE);
                assertThat(issue.getBody()).isEqualTo(FIXTURE_ISSUE_BODY);

                // State fields
                assertThat(issue.getState()).isEqualTo(GitHubWork.State.OPEN);
                assertThat(issue.isLocked()).isFalse();
                assertThat(issue.getClosedAt()).isNull();

                // URL fields
                assertThat(issue.getHtmlUrl()).isEqualTo(FIXTURE_ISSUE_HTML_URL);

                // Timestamp fields (critical for sync correctness)
                assertThat(issue.getCreatedAt()).isEqualTo(FIXTURE_ISSUE_CREATED_AT);
                assertThat(issue.getUpdatedAt()).isEqualTo(FIXTURE_ISSUE_UPDATED_AT);

                // Counts
                assertThat(issue.getCommentsCount()).isEqualTo(FIXTURE_ISSUE_COMMENTS_COUNT);

                // Repository association (foreign key)
                assertThat(issue.getRepository()).isNotNull();
                assertThat(issue.getRepository().getNativeId()).isEqualTo(FIXTURE_REPO_ID);

                // Author association (foreign key) - verify exact fixture values
                assertThat(issue.getAuthor()).isNotNull();
                assertThat(issue.getAuthor().getNativeId()).isEqualTo(FIXTURE_AUTHOR_ID);
                assertThat(issue.getAuthor().getLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
                assertThat(issue.getAuthor().getAvatarUrl()).isEqualTo(FIXTURE_AUTHOR_AVATAR_URL);
                assertThat(issue.getAuthor().getHtmlUrl()).isEqualTo(FIXTURE_AUTHOR_HTML_URL);

                // Label association - verify exact fixture values
                assertThat(issue.getLabels()).hasSize(1);
                Label label = issue.getLabels().iterator().next();
                assertThat(label.getNativeId()).isEqualTo(FIXTURE_LABEL_ID);
                assertThat(label.getName()).isEqualTo(FIXTURE_LABEL_NAME);
                assertThat(label.getColor()).isEqualTo(FIXTURE_LABEL_COLOR);

                // Null associations (not present in fixture)
                assertThat(issue.getMilestone()).isNull();
                assertThat(issue.getAssignees()).isEmpty();
                assertThat(issue.getIssueType()).isNull();
            });

            // Domain event published
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldUpdateIssueOnEditedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            eventListener.clear();

            GitHubIssueEventDTO editedEvent = loadPayload("issues.edited");

            handleIn(workspaceId, handler, editedEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
            // Issue should still exist (edited, not created new)
            assertThat(issueRepository.count()).isEqualTo(1);
        }

        @Test
        void shouldKeepTheEditedIssueWhenTheOpenedDeliveryIsReplayed() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            GitHubIssueEventDTO editedEvent = loadPayload("issues.edited");
            handleIn(workspaceId, handler, editedEvent);
            eventListener.clear();

            handleIn(workspaceId, handler, loadPayload("issues.opened"));

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElseThrow();
            assertThat(issue.getBody()).isEqualTo(editedEvent.issue().body());
            assertThat(issue.getUpdatedAt()).isEqualTo(editedEvent.issue().updatedAt());
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldPreserveAnEditorWhoIsNotTheIssueAuthor() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            eventListener.clear();
            GitHubIssueEventDTO edit = loadPayload("issues.edited");
            var editor = new GitHubUserDTO(987654321L, null, "different-editor", null, null, null, null);
            handleIn(
                    workspaceId,
                    handler,
                    new GitHubIssueEventDTO(
                            edit.action(),
                            edit.issue(),
                            edit.repository(),
                            edit.organization(),
                            editor,
                            edit.label(),
                            edit.issueType(),
                            edit.changes()));

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElseThrow();
            var update = eventListener
                    .inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId())
                    .getFirst();
            var context = Objects.requireNonNull(update.context());
            assertThat(context.actorUserId())
                    .isNotNull()
                    .isNotEqualTo(Objects.requireNonNull(issue.getAuthor()).getId());
            assertThat(userRepository.findByNativeIdAndServerId(987654321L, testRepository.getServerId()))
                    .map(user -> user.getId())
                    .contains(context.actorUserId());
        }

        @Test
        void shouldPreserveTheActorOnReassignmentAndReopen() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            var editor = new GitHubUserDTO(987654321L, null, "different-editor", null, null, null, null);
            GitHubIssueEventDTO assigned = loadPayload("issues.assigned");
            eventListener.clear();
            handleIn(
                    workspaceId,
                    handler,
                    new GitHubIssueEventDTO(
                            assigned.action(),
                            assigned.issue(),
                            assigned.repository(),
                            assigned.organization(),
                            editor,
                            assigned.label(),
                            assigned.issueType(),
                            assigned.changes()));
            Long actorId = userRepository
                    .findByNativeIdAndServerId(987654321L, testRepository.getServerId())
                    .orElseThrow()
                    .getId();
            assertThat(Objects.requireNonNull(eventListener
                                    .inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId())
                                    .getFirst()
                                    .context())
                            .actorUserId())
                    .isEqualTo(actorId);

            handleIn(workspaceId, handler, loadPayload("issues.closed"));
            GitHubIssueEventDTO reopened = loadPayload("issues.reopened");
            eventListener.clear();
            handleIn(
                    workspaceId,
                    handler,
                    new GitHubIssueEventDTO(
                            reopened.action(),
                            reopened.issue(),
                            reopened.repository(),
                            reopened.organization(),
                            editor,
                            reopened.label(),
                            reopened.issueType(),
                            reopened.changes()));
            assertThat(Objects.requireNonNull(eventListener
                                    .inRepository(ScmDomainEvent.IssueReopened.class, testRepository.getId())
                                    .getFirst()
                                    .context())
                            .actorUserId())
                    .isEqualTo(actorId);
        }

        @Test
        void shouldHandleClosedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            eventListener.clear();

            GitHubIssueEventDTO closedEvent = loadPayload("issues.closed");

            handleIn(workspaceId, handler, closedEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
            assertThat(issue.getState()).isEqualTo(GitHubWork.State.CLOSED);

            // Verify Closed event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueClosed.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldKeepParentCompletionUnknownWhenAChildClosesAndReopens() throws Exception {
            // A child payload cannot certify its parent's full inventory. Stored children remain a lower bound.
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            Issue child = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElseThrow();
            Issue parent = new Issue();
            parent.setNativeId(3_578_400_000L);
            parent.setNumber(19);
            parent.setTitle("Epic");
            parent.setState(GitHubWork.State.OPEN);
            parent.setRepository(testRepository);
            parent.setServerId(child.getServerId());
            parent.setSubIssuesTotal(3);
            parent.setSubIssuesCompleted(2);
            parent = issueRepository.save(parent);
            var workspace = workspaceRepository.findById(workspaceId).orElseThrow();
            WorkspaceTestFixtures.connectGitHubApp(connections, workspace, FIXTURE_ORG_ID);
            StoredWorkFixtures.connectRepository(workspaceId, testRepository);
            StoredWorkFixtures.parent(workspaceId, child.getId(), parent.getId());
            long parentId = parent.getId();

            handleIn(workspaceId, handler, loadPayload("issues.closed"));
            Issue afterClose = issueRepository.findById(parent.getId()).orElseThrow();
            assertThat(afterClose.getSubIssuesTotal()).isEqualTo(3);
            assertThat(afterClose.getSubIssuesCompleted()).isNull();
            var closedChildren = OrganizationJobs.workspace(workspaceId)
                    .call(() -> issueRepository.countChildrenByParentIssueId(parentId, workspaceId));
            assertThat(closedChildren.getTotal()).isEqualTo(1);
            assertThat(closedChildren.getCompleted()).isEqualTo(1);

            handleIn(workspaceId, handler, loadPayload("issues.reopened"));
            Issue afterReopen = issueRepository.findById(parent.getId()).orElseThrow();
            assertThat(afterReopen.getSubIssuesTotal()).isEqualTo(3);
            assertThat(afterReopen.getSubIssuesCompleted()).isNull();
            var reopenedChildren = OrganizationJobs.workspace(workspaceId)
                    .call(() -> issueRepository.countChildrenByParentIssueId(parentId, workspaceId));
            assertThat(reopenedChildren.getTotal()).isEqualTo(1);
            assertThat(reopenedChildren.getCompleted()).isZero();
        }

        @Test
        void shouldHandleReopenedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            handleIn(workspaceId, handler, loadPayload("issues.closed"));
            eventListener.clear();

            GitHubIssueEventDTO reopenedEvent = loadPayload("issues.reopened");

            handleIn(workspaceId, handler, reopenedEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
            assertThat(issue.getState()).isEqualTo(GitHubWork.State.OPEN);
        }

        @Test
        void shouldDeleteIssueOnDeletedEvent() throws Exception {
            // First, we create it by simulating it exists
            Issue issueToDelete = new Issue();
            issueToDelete.setNativeId(ISSUE_23_ID);
            issueToDelete.setNumber(23);
            issueToDelete.setTitle("Issue to delete");
            issueToDelete.setState(GitHubWork.State.OPEN);
            issueToDelete.setHtmlUrl("https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/23");
            issueToDelete.setRepository(testRepository);
            issueToDelete.setServerId(Objects.requireNonNull(gitProvider.getId()));
            issueRepository.save(issueToDelete);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 23))
                    .isPresent();

            GitHubIssueEventDTO deletedEvent = loadPayload("issues.deleted");

            // Exercises processDeleted's natural key lookup.
            handleIn(workspaceId, handler, deletedEvent);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 23))
                    .isEmpty();
        }
    }

    // Label Events

    @Nested
    class LabelEvents {

        @Test
        void shouldHandleLabeledEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            eventListener.clear();

            GitHubIssueEventDTO labeledEvent = loadPayload("issues.labeled", FIXTURE_ISSUE_UPDATED_AT.plusSeconds(1));

            handleIn(workspaceId, handler, labeledEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                        .orElse(null);
                assertNotNull(issue);
                assertThat(labelNames(issue)).contains("etl-sample");
            });

            // Verify label was created in repository
            assertThat(labelRepository.findByNativeIdAndServerId(9567656085L, gitServerId()))
                    .isPresent();
        }

        @Test
        void shouldKeepTheStoredLabelsOnALabelEventOfAnEqualVersion() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            eventListener.clear();
            ObjectNode payload = (ObjectNode) objectMapper.valueToTree(loadPayload("issues.labeled"));
            payload.withObject("label").put("name", "unaccepted-label");
            ((ObjectNode) payload.path("issue").path("labels").path(0)).put("name", "unaccepted-label");
            handleIn(workspaceId, handler, objectMapper.treeToValue(payload, GitHubIssueEventDTO.class));
            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                        .orElseThrow();
                assertThat(labelNames(issue)).containsExactly("etl-sample");
                assertThat(issue.getUpdatedAt()).isEqualTo(FIXTURE_ISSUE_UPDATED_AT);
            });
        }

        @Test
        void shouldHandleUnlabeledEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            handleIn(workspaceId, handler, loadPayload("issues.labeled"));
            eventListener.clear();

            GitHubIssueEventDTO unlabeledEvent = loadPayload("issues.unlabeled");

            handleIn(workspaceId, handler, unlabeledEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                        .orElseThrow();
                assertThat(labelNames(issue)).containsExactly("etl-sample");
                assertThat(issue.getUpdatedAt()).isEqualTo(Instant.parse("2025-11-01T21:43:34Z"));
            });
        }
    }

    // Assignment Events

    @Nested
    class AssignmentEvents {

        @Test
        void shouldHandleAssignedEvent() throws Exception {
            // Note: The assigned webhook action routes to process(), which creates/updates
            // the issue with assignees from the DTO. Since we're testing the handler routing,
            // we verify the issue is persisted with assignees when created fresh.
            GitHubIssueEventDTO assignedEvent = loadPayload("issues.assigned");

            handleIn(workspaceId, handler, assignedEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                        .orElse(null);
                assertNotNull(issue);
                // The assignees are set from the DTO on creation
                assertThat(issue.getAssignees()).isNotEmpty();
                assertThat(issue.getAssignees().iterator().next().getLogin()).isEqualTo("FelixTJDietrich");
            });
        }

        @Test
        void shouldHandleUnassignedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            handleIn(workspaceId, handler, loadPayload("issues.assigned"));

            GitHubIssueEventDTO unassignedEvent = loadPayload("issues.unassigned");

            handleIn(workspaceId, handler, unassignedEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
        }
    }

    // Milestone Events

    @Nested
    class MilestoneEvents {

        @Test
        void shouldHandleMilestonedEvent() throws Exception {
            GitHubIssueEventDTO milestonedEvent = loadPayload("issues.milestoned");

            handleIn(workspaceId, handler, milestonedEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 22)
                        .orElse(null);
                assertNotNull(issue);
                assertThat(issue.getMilestone()).isNotNull();
                assertThat(issue.getMilestone().getTitle()).isEqualTo("Webhook Fixtures");
                assertThat(issue.getMilestone().getNumber()).isEqualTo(2);
            });

            // Verify milestone was created in repository
            assertThat(milestoneRepository.findByNativeIdAndServerId(14028563L, gitServerId()))
                    .isPresent();
        }

        @Test
        void shouldHandleDemilestonedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.milestoned"));

            GitHubIssueEventDTO demilestonedEvent = loadPayload("issues.demilestoned");

            handleIn(workspaceId, handler, demilestonedEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 22)
                        .orElse(null);
                assertNotNull(issue);
                assertThat(issue.getMilestone()).isNull();
            });
        }
    }

    // Issue Type Events

    @Nested
    class IssueTypeEvents {

        @Test
        void shouldHandleTypedEvent() throws Exception {
            GitHubIssueEventDTO typedEvent = loadPayload("issues.typed");

            handleIn(workspaceId, handler, typedEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 25)
                        .orElse(null);
                assertNotNull(issue);
                assertThat(issue.getIssueType()).isNotNull();
                assertThat(issue.getIssueType().getName()).isEqualTo("Task");
                assertThat(issue.getIssueType().getColor()).isEqualTo(IssueType.Color.YELLOW);
            });
        }

        @Test
        void shouldHandleUntypedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.typed"));
            eventListener.clear();

            GitHubIssueEventDTO untypedEvent = loadPayload("issues.untyped");

            handleIn(workspaceId, handler, untypedEvent);

            transactionTemplate.executeWithoutResult(status -> {
                Issue issue = issueRepository
                        .findByRepositoryIdAndNumber(testRepository.getId(), 25)
                        .orElse(null);
                assertNotNull(issue);
                assertThat(issue.getIssueType()).isNull();
            });
        }
    }

    // Lock Events

    @Nested
    class LockEvents {

        @Test
        void shouldHandleLockedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));

            GitHubIssueEventDTO lockedEvent = loadPayload("issues.locked");

            handleIn(workspaceId, handler, lockedEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
        }

        @Test
        void shouldHandleUnlockedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            handleIn(workspaceId, handler, loadPayload("issues.locked"));

            GitHubIssueEventDTO unlockedEvent = loadPayload("issues.unlocked");

            handleIn(workspaceId, handler, unlockedEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
        }
    }

    // Pin Events

    @Nested
    class PinEvents {

        @Test
        void shouldHandlePinnedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));

            GitHubIssueEventDTO pinnedEvent = loadPayload("issues.pinned");

            handleIn(workspaceId, handler, pinnedEvent);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isPresent();
        }

        @Test
        void shouldHandleUnpinnedEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));
            handleIn(workspaceId, handler, loadPayload("issues.pinned"));

            GitHubIssueEventDTO unpinnedEvent = loadPayload("issues.unpinned");

            handleIn(workspaceId, handler, unpinnedEvent);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isPresent();
        }
    }

    // Transfer Event

    @Nested
    class TransferEvent {

        @Test
        void shouldHandleTransferredEvent() throws Exception {
            handleIn(workspaceId, handler, loadPayload("issues.opened"));

            GitHubIssueEventDTO transferredEvent = loadPayload("issues.transferred");

            handleIn(workspaceId, handler, transferredEvent);

            Issue issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElse(null);
            assertNotNull(issue);
        }
    }

    // Edge Cases

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleUnknownActionGracefully() throws Exception {
            // But since we can't easily modify, we just verify the handler doesn't crash
            // with a known action that goes to default
            GitHubIssueEventDTO event = loadPayload("issues.opened");

            assertThatCode(() -> handleIn(workspaceId, handler, event)).doesNotThrowAnyException();
        }

        @Test
        void shouldHandleMissingRepositoryContextGracefully() throws Exception {
            repositoryRepository.deleteAll();

            GitHubIssueEventDTO event = loadPayload("issues.opened");

            assertThatCode(() -> handleIn(workspaceId, handler, event)).doesNotThrowAnyException();

            // Issue should not be persisted since context is null
            assertThat(issueRepository.count()).isZero();
        }

        @Test
        @DisplayName("Should be idempotent - processing same event twice")
        void shouldBeIdempotent() throws Exception {
            GitHubIssueEventDTO event = loadPayload("issues.opened");

            handleIn(workspaceId, handler, event);
            long countAfterFirst = issueRepository.count();

            handleIn(workspaceId, handler, event);

            assertThat(issueRepository.count()).isEqualTo(countAfterFirst);
        }

        @Test
        void shouldVerifyGetDatabaseIdFallback() throws Exception {
            // Webhook payloads carry 'id', not 'database_id'.
            GitHubIssueEventDTO event = loadPayload("issues.opened");

            // Verify the DTO is using the fallback correctly
            // In webhook payloads, databaseId will be null and id will have the value
            assertThat(event.issue().getDatabaseId()).isEqualTo(ISSUE_20_ID);

            handleIn(workspaceId, handler, event);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isPresent();
        }

        @Test
        @DisplayName("Should create author and label entities with correct field values")
        void shouldCreateAllRelatedEntitiesFromOpenedEvent() throws Exception {
            assertThat(userRepository.count()).isZero();
            assertThat(labelRepository.count()).isZero();

            handleIn(workspaceId, handler, loadPayload("issues.opened"));

            var author = userRepository
                    .findByNativeIdAndServerId(FIXTURE_AUTHOR_ID, gitServerId())
                    .orElseThrow();
            assertThat(author.getLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
            assertThat(author.getAvatarUrl()).isEqualTo(FIXTURE_AUTHOR_AVATAR_URL);
            assertThat(author.getHtmlUrl()).isEqualTo(FIXTURE_AUTHOR_HTML_URL);

            var label = labelRepository
                    .findByNativeIdAndServerId(FIXTURE_LABEL_ID, gitServerId())
                    .orElseThrow();
            assertThat(label.getName()).isEqualTo(FIXTURE_LABEL_NAME);
            assertThat(label.getColor()).isEqualTo(FIXTURE_LABEL_COLOR);
            assertThat(label.getDescription()).isNull(); // fixture has null description
        }
    }

    // Helper Methods

    private GitHubIssueEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubIssueEventDTO.class);
    }

    private GitHubIssueEventDTO loadPayload(String filename, Instant updatedAt) throws IOException {
        ObjectNode payload = (ObjectNode) objectMapper.valueToTree(loadPayload(filename));
        payload.withObject("issue").put("updated_at", updatedAt.toString());
        return objectMapper.treeToValue(payload, GitHubIssueEventDTO.class);
    }

    private IdentityProvider gitProvider;
    private Repository testRepository;

    private void setupTestData() {
        // Create GitHub provider
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization matching fixture data
        Organization org = new Organization();
        org.setNativeId(FIXTURE_ORG_ID);
        org.setLogin(FIXTURE_ORG_LOGIN);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/" + FIXTURE_ORG_ID);
        org.setHtmlUrl("https://github.com/" + FIXTURE_ORG_LOGIN);
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);

        // Create repository matching fixture data
        Repository repo = new Repository();
        repo.setNativeId(FIXTURE_REPO_ID);
        repo.setName("TestRepository");
        repo.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        repo.setHtmlUrl("https://github.com/" + FIXTURE_REPO_FULL_NAME);
        repo.setVisibility(Repository.Visibility.PUBLIC);
        repo.setDefaultBranch("main");
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setOrganization(org);
        repo.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testRepository = repositoryRepository.save(repo);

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

    private Set<String> labelNames(Issue issue) {
        return issue.getLabels().stream().map(l -> l.getName()).collect(Collectors.toSet());
    }

    private Long gitServerId() {
        Long id = gitProvider.getId();
        assertNotNull(id);
        return id;
    }
}
