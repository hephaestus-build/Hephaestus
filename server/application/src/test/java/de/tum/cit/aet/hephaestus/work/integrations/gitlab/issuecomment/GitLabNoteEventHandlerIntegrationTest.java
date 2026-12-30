package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RefusedPublication;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabHeadPipeline;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Integration tests: JSON fixtures → DTO → handler → processor → DB. */
@Tag("integration")
@DisplayName("GitLab Note Message Handler")
class GitLabNoteEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<ProviderEventProof> deliveryProofs;

    @Autowired
    private ConnectionSettings routeSettings;

    private Workspace savedWorkspace;

    @Autowired
    private GitLabProjectAdmission projectAdmission;

    // Native IDs from fixtures
    private static final long NATIVE_NOTE_ID = 4406174L;
    private static final long NATIVE_ISSUE_ID = 422296L;
    private static final int ISSUE_IID = 5;
    private static final long NATIVE_USER_ID = 90001L;
    private static final long NATIVE_MR_NOTE_ID = 4406178L;
    private static final long NATIVE_MR_ID = 334047L;
    private static final int MR_IID = 2;

    // Fixture values
    private static final String FIXTURE_NOTE_BODY = "I'll start working on this feature";
    private static final String FIXTURE_NOTE_UPDATED_BODY =
            "Updated: I'll start working on this feature - high priority\\!";
    private static final String FIXTURE_MR_NOTE_BODY =
            "LGTM\\! Just a minor suggestion: consider adding error handling.";
    private static final String FIXTURE_MR_NOTE_UPDATED_BODY =
            "Updated: Consider adding error handling here. Also add input validation.";
    private static final String FIXTURE_NOTE_URL =
            "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5#note_4406174";
    private static final String FIXTURE_AUTHOR_LOGIN = "ab12cde";

    // Repository/org setup
    private static final String FIXTURE_ORG_LOGIN = "hephaestustest";
    private static final String FIXTURE_REPO_FULL_NAME = "hephaestustest/demo-repository";

    @Autowired
    private GitLabNoteEventHandler handler;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private IssueCommentRepository commentRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private PullRequestReviewRepository reviewRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SharedEventRecorder eventListener;

    @Autowired
    private PullRequestReviewThreadRepository threadRepository;

    @Autowired
    private PullRequestReviewCommentRepository reviewCommentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GitLabPullRequestReviewThreadProcessor threadProcessor;

    @Autowired
    private GitLabPullRequestReviewCommentProcessor reviewCommentProcessor;

    @Autowired
    private GitLabIssueCommentProcessor issueCommentProcessor;

    @Autowired
    private GitLabReviewReconciler reviewReconciler;

    @Autowired
    private GitLabMergeRequestReadiness mergeRequestReadiness;

    @Autowired
    private GitLabGraphQlResponseHandler graphQlResponseHandler;

    @Autowired
    private GitLabSyncProperties gitLabProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DeletedItems deletedItems;

    @Autowired
    private DeletedIssues deletedIssues;

    @Autowired
    private MeterRegistry meters;

    private long workspaceId;
    private long connectionId;
    private Repository savedRepo;
    private IdentityProvider savedProvider;
    private Issue savedIssue;
    private PullRequest savedPr;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    @Test
    void returnsCorrectEventType() {
        assertThat(handler.eventName()).isEqualTo("note");
    }

    @Nested
    class IssueNotes {

        @Test
        void shouldCreateCommentFromIssueNote() throws Exception {
            handleOnRoute(loadPayload("note.issue.create"));

            transactionTemplate.executeWithoutResult(status -> {
                List<IssueComment> comments = commentRepository.findAll();
                assertThat(comments).hasSize(1);

                IssueComment comment = comments.get(0);
                assertThat(comment.getNativeId()).isEqualTo(NATIVE_NOTE_ID);
                assertThat(comment.getBody()).isEqualTo(FIXTURE_NOTE_BODY);
                assertThat(comment.getHtmlUrl()).isEqualTo(FIXTURE_NOTE_URL);
                assertNotNull(comment.getIssue());
                assertThat(comment.getIssue().getId()).isEqualTo(savedIssue.getId());
                assertThat(comment.getAuthor()).isNotNull();
                assertThat(comment.getAuthor().getLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
                assertThat(comment.getProviderId()).isEqualTo(savedProvider.getId());
            });

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, savedRepo.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldUpdateCommentOnIssueNoteUpdate() throws Exception {
            handleOnRoute(loadPayload("note.issue.create"));
            eventListener.clear();

            handleOnRoute(loadPayload("note.issue.update"));

            transactionTemplate.executeWithoutResult(status -> {
                List<IssueComment> comments = commentRepository.findAll();
                assertThat(comments).hasSize(1);

                IssueComment comment = comments.get(0);
                assertThat(comment.getNativeId()).isEqualTo(NATIVE_NOTE_ID);
                assertThat(comment.getBody()).isEqualTo(FIXTURE_NOTE_UPDATED_BODY);
            });

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, savedRepo.getId()))
                    .hasSize(1);
        }
    }

    @Nested
    class MergeRequestNotes {

        @Test
        void shouldCreateCommentFromMrNote() throws Exception {
            handleOnRoute(loadPayload("note.mergerequest.create"));

            transactionTemplate.executeWithoutResult(status -> {
                List<IssueComment> comments = commentRepository.findAll();
                assertThat(comments).hasSize(1);

                IssueComment comment = comments.get(0);
                assertThat(comment.getNativeId()).isEqualTo(NATIVE_MR_NOTE_ID);
                assertThat(comment.getBody()).isEqualTo(FIXTURE_MR_NOTE_BODY);
                assertNotNull(comment.getIssue());
                assertThat(comment.getIssue().getId()).isEqualTo(savedPr.getId());
            });

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, savedRepo.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldKeepTheReplyMarkerFromTheWebhookBody() throws Exception {
            String body = "Already running.\n"
                    + DeliveryKeys.replyMarker(
                            DeliveryKeys.key(DeliveryKeys.Kind.REPLY, workspaceId, "webhook fixture"));
            var delivery = payload("note.mergerequest.create");
            ((ObjectNode) delivery.path("object_attributes")).put("note", body);

            handleOnRoute(objectMapper.treeToValue(delivery, GitLabNoteEventDTO.class));

            assertThat(commentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, savedPr.getProviderId()))
                    .hasValueSatisfying(stored -> assertThat(stored.getBody()).isEqualTo(body));
        }

        @Test
        void shouldKeepTheReplyMarkerFromTheSyncedNoteBody() {
            String body = "Already running.\n"
                    + DeliveryKeys.replyMarker(DeliveryKeys.key(DeliveryKeys.Kind.REPLY, workspaceId, "sync fixture"));
            var note = new GitLabIssueCommentProcessor.SyncNoteData(
                    NATIVE_MR_NOTE_ID,
                    body,
                    savedPr.getHtmlUrl() + "#note_" + NATIVE_MR_NOTE_ID,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:14Z");

            issueCommentProcessor.processFromSync(
                    note, savedPr, savedPr.getProviderId(), workspaceId, null, CommentRead.UNCONFIRMED);

            assertThat(commentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, savedPr.getProviderId()))
                    .hasValueSatisfying(stored -> assertThat(stored.getBody()).isEqualTo(body));
        }

        @Test
        void shouldUpdateCommentFromMrNoteUpdate() throws Exception {
            handleOnRoute(loadPayload("note.mergerequest.create"));
            eventListener.clear();

            handleOnRoute(loadPayload("note.mergerequest.update"));

            transactionTemplate.executeWithoutResult(status -> {
                List<IssueComment> comments = commentRepository.findAll();
                assertThat(comments).hasSize(1);

                IssueComment comment = comments.get(0);
                assertThat(comment.getNativeId()).isEqualTo(NATIVE_MR_NOTE_ID);
                assertThat(comment.getBody()).isEqualTo(FIXTURE_MR_NOTE_UPDATED_BODY);
            });

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, savedRepo.getId()))
                    .hasSize(1);
        }
    }

    // The envelope user is who acted: for an edit, the editor. The note and its parent name their own author_id.
    @Nested
    class Authors {

        private static final long EDITOR_ID = 90_002L;
        private static final long PARENT_AUTHOR_ID = 90_003L;
        private static final String PARENT_AUTHOR_LOGIN = "xy34fgh";

        @ParameterizedTest
        @ValueSource(strings = {"issue", "mergeRequest", "diff"})
        void shouldStoreTheNoteUnderItsAuthorWhenSomeoneElseEditsItFirst(String path) throws Exception {
            userRepository.save(TestUserFactory.createUser(NATIVE_USER_ID, FIXTURE_AUTHOR_LOGIN, savedProvider));
            ObjectNode payload = payload(path, true);
            payload.putObject("user")
                    .put("id", EDITOR_ID)
                    .put("username", "tutor")
                    .put("name", "Tutor")
                    .put("avatar_url", "");

            receive(payload);

            assertThat(storedNoteAuthor(path)).isEqualTo(FIXTURE_AUTHOR_LOGIN);
        }

        @ParameterizedTest
        @ValueSource(strings = {"issue", "mergeRequest", "diff"})
        void shouldStoreTheParentStubUnderTheParentAuthorWhenANoteArrivesFirst(String path) throws Exception {
            commentRepository.deleteAll();
            issueRepository.deleteAll();
            userRepository.save(TestUserFactory.createUser(PARENT_AUTHOR_ID, PARENT_AUTHOR_LOGIN, savedProvider));
            ObjectNode payload = payload(path, false);
            ObjectNode parent = (ObjectNode) payload.get("issue".equals(path) ? "issue" : "merge_request");
            parent.put("author_id", PARENT_AUTHOR_ID);
            String words = parent.get("description").asString();

            receive(payload);

            transactionTemplate.executeWithoutResult(status -> {
                Issue stub = "issue".equals(path)
                        ? issueRepository
                                .findByRepositoryIdAndNumber(savedRepo.getId(), ISSUE_IID)
                                .orElseThrow()
                        : pullRequestRepository
                                .findByRepositoryIdAndNumber(savedRepo.getId(), MR_IID)
                                .orElseThrow();
                assertThat(stub.getBody()).isEqualTo(words);
                assertNotNull(stub.getAuthor());
                assertThat(stub.getAuthor().getLogin()).isEqualTo(PARENT_AUTHOR_LOGIN);
                if (stub instanceof PullRequest mergeRequest)
                    assertThat(mergeRequest.countsKnown())
                            .as("a note says nothing about the size of the change")
                            .isFalse();
            });
            assertThat(storedNoteAuthor(path)).isEqualTo(FIXTURE_AUTHOR_LOGIN);
        }

        /**
         * A note on a parent that the mirror does not hold yet creates the parent from the note's payload. When the
         * parent's author is erased and GitLab reports them no longer, the parent names their tombstone and keeps no
         * words, while the live note keeps its author (#6208).
         */
        @ParameterizedTest
        @ValueSource(strings = {"issue", "mergeRequest", "diff"})
        void shouldStoreTheParentStubOfAnErasedAuthorWithoutItsWords(String path) throws Exception {
            commentRepository.deleteAll();
            issueRepository.deleteAll();
            long providerId = Objects.requireNonNull(savedProvider.getId());
            restrict(PARENT_AUTHOR_ID);
            ObjectNode payload = payload(path, false);
            ((ObjectNode) payload.get("issue".equals(path) ? "issue" : "merge_request"))
                    .put("author_id", PARENT_AUTHOR_ID);

            receive(payload);

            int number = "issue".equals(path) ? ISSUE_IID : MR_IID;
            assertThat(jdbcTemplate.queryForMap(
                            "SELECT author_id,title,body,html_url,authored_text_erased FROM issue"
                                    + " WHERE repository_id=? AND number=?",
                            savedRepo.getId(),
                            number))
                    .as("the erased author's parent stub")
                    .containsEntry("author_id", null)
                    .containsEntry("title", "Erased work")
                    .containsEntry("body", null)
                    .containsEntry("html_url", null)
                    .containsEntry("authored_text_erased", true);
            assertThat(jdbcTemplate.queryForMap(
                            "SELECT id,login FROM \"user\" WHERE native_id=? AND provider_id=?",
                            PARENT_AUTHOR_ID,
                            providerId))
                    .as("the erased author's tombstone")
                    .satisfies(row -> assertThat(row.get("login")).isEqualTo("erased:" + row.get("id")));
            assertThat(storedNoteAuthor(path)).isEqualTo(FIXTURE_AUTHOR_LOGIN);
        }

        /**
         * An earlier release stored note A under its editor, with comment facts in two workspaces, and note B with words
         * but no author. Once GitLab's author of both is erased, the next delivery of each leaves the row with no author
         * and no words, and no workspace keeps a fact of either (#6206). A hook that names the id of note C, stored on
         * an issue of another repository, leaves C and its fact alone.
         */
        @ParameterizedTest
        @ValueSource(strings = {"issue", "mergeRequest"})
        void shouldWithholdEveryStoredNoteOfAnErasedAuthorInEveryWorkspace(String path) throws Exception {
            long noteA = "issue".equals(path) ? NATIVE_NOTE_ID : NATIVE_MR_NOTE_ID;
            long noteB = noteA + 1_000;
            long noteC = noteA + 2_000;
            receive(payload(path, false));
            ObjectNode legacy = payload(path, false);
            ((ObjectNode) legacy.get("object_attributes")).put("id", noteB);
            receive(legacy);
            long editor = Objects.requireNonNull(userRepository
                    .save(TestUserFactory.createUser(EDITOR_ID, "tutor", savedProvider))
                    .getId());
            jdbcTemplate.update("UPDATE issue_comment SET author_id=? WHERE native_id=?", editor, noteA);
            jdbcTemplate.update("UPDATE issue_comment SET author_id=NULL WHERE native_id=?", noteB);
            long other = Objects.requireNonNull(workspaceRepository
                    .save(WorkspaceTestFixtures.activeWorkspace("other-" + UUID.randomUUID()))
                    .getId());
            long a = noteRow(noteA);
            long b = noteRow(noteB);
            for (long workspace : List.of(workspaceId, other)) {
                fact(workspace, editor, a);
                fact(workspace, editor, b);
            }
            long c = noteOfAnotherRepository(noteC, editor);
            fact(other, editor, c);
            restrict(NATIVE_USER_ID);

            for (long note : List.of(noteA, noteB, noteC)) {
                ObjectNode edit = payload(path, true);
                ((ObjectNode) edit.get("object_attributes")).put("id", note);
                receive(edit);
            }

            for (long row : List.of(a, b))
                assertThat(jdbcTemplate.queryForMap("SELECT author_id, body FROM issue_comment WHERE id=?", row))
                        .as("note %s", row)
                        .containsEntry("author_id", null)
                        .containsEntry("body", null);
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM activity_event WHERE target_type='issue_comment' AND target_id IN (?,?)",
                            Long.class,
                            a,
                            b))
                    .as("no workspace keeps a fact of a withheld note")
                    .isZero();
            eventListener.clear();
            ObjectNode again = payload(path, true);
            ((ObjectNode) again.get("object_attributes")).put("id", noteA);
            receive(again);
            assertThat(jdbcTemplate.queryForMap("SELECT author_id, body FROM issue_comment WHERE id=?", a))
                    .as("note A after a redelivery")
                    .containsEntry("author_id", null)
                    .containsEntry("body", null);
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentAuthorCorrected.class, savedRepo.getId()))
                    .as("a redelivery publishes no second correction")
                    .isEmpty();
            assertThat(jdbcTemplate.queryForMap("SELECT author_id, body FROM issue_comment WHERE id=?", c))
                    .as("the note of another repository")
                    .containsEntry("author_id", editor)
                    .containsEntry("body", "Other words");
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM activity_event WHERE target_type='issue_comment' AND target_id=?",
                            Long.class,
                            c))
                    .isOne();
        }

        private long noteRow(long nativeId) {
            return Objects.requireNonNull(jdbcTemplate.queryForObject(
                    "SELECT id FROM issue_comment WHERE native_id=? AND provider_id=?",
                    Long.class,
                    nativeId,
                    savedProvider.getId()));
        }

        /** A note on an issue of another repository, seeded with foreign keys unchecked. */
        private long noteOfAnotherRepository(long nativeId, long author) {
            long id = nativeId + 7_000_000L;
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.execute("SET LOCAL session_replication_role = 'replica'");
                var rows = new SchemaRowSeeder(jdbcTemplate);
                rows.insert(
                        "issue",
                        Map.of(
                                "id",
                                id,
                                "native_id",
                                id,
                                "provider_id",
                                Objects.requireNonNull(savedProvider.getId()),
                                "repository_id",
                                id,
                                "number",
                                1,
                                "issue_type",
                                "ISSUE",
                                "state",
                                "OPEN",
                                "title",
                                "Other issue"));
                rows.insert(
                        "issue_comment",
                        Map.of(
                                "id", id,
                                "native_id", nativeId,
                                "provider_id", Objects.requireNonNull(savedProvider.getId()),
                                "issue_id", id,
                                "author_id", author,
                                "body", "Other words"));
            });
            return id;
        }

        /**
         * A withheld note carries the erased-text mark. A later delivery that names another author, or none, cannot
         * write the words back, as the erasure and the sweep no longer find a row without an author (#6208).
         */
        @ParameterizedTest
        @CsvSource({
            "issue, another",
            "issue, none",
            "mergeRequest, another",
            "mergeRequest, none",
            "diff, another",
            "diff, none"
        })
        void shouldKeepAWithheldNoteBlankWhenALaterDeliveryNamesAnotherAuthorOrNone(String path, String nextAuthor)
                throws Exception {
            receive(payload(path, false));
            restrict(NATIVE_USER_ID);
            receive(payload(path, true));
            ObjectNode next = payload(path, true);
            ObjectNode attributes = (ObjectNode) next.get("object_attributes");
            if ("none".equals(nextAuthor)) {
                attributes.remove("author_id");
            } else {
                attributes.put("author_id", EDITOR_ID);
                next.putObject("user")
                        .put("id", EDITOR_ID)
                        .put("username", "tutor")
                        .put("name", "Tutor")
                        .put("avatar_url", "");
            }

            receive(next);

            String table = "diff".equals(path) ? "pull_request_review_comment" : "issue_comment";
            long note = "issue".equals(path) ? NATIVE_NOTE_ID : NATIVE_MR_NOTE_ID;
            assertThat(jdbcTemplate.queryForMap(
                            "SELECT author_id, body, authored_text_erased FROM " + table + " WHERE native_id=?", note))
                    .containsEntry("author_id", null)
                    .containsEntry("body", null)
                    .containsEntry("authored_text_erased", true);
        }

        /**
         * A diff note of an erased author, stored with its COMMENTED review before the erasure, loses its author, words
         * and review on the next delivery, and the emptied review goes. A redelivery changes nothing again (#6206).
         */
        @Test
        void shouldWithholdAStoredDiffNoteOfAnErasedAuthorAndDropItsEmptyReview() throws Exception {
            receive(payload("diff", false));
            Long review = jdbcTemplate.queryForObject(
                    "SELECT review_id FROM pull_request_review_comment WHERE native_id=?",
                    Long.class,
                    NATIVE_MR_NOTE_ID);
            assertThat(review).as("the note's COMMENTED review").isNotNull();
            restrict(NATIVE_USER_ID);
            eventListener.clear();

            receive(payload("diff", true));

            assertThat(jdbcTemplate.queryForMap(
                            "SELECT author_id, body, review_id FROM pull_request_review_comment WHERE native_id=?",
                            NATIVE_MR_NOTE_ID))
                    .containsEntry("author_id", null)
                    .containsEntry("body", null)
                    .containsEntry("review_id", null);
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM pull_request_review WHERE id=?", Long.class, review))
                    .as("the emptied review")
                    .isZero();
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewCommentAuthorCorrected.class, savedRepo.getId()))
                    .hasSize(1);

            eventListener.clear();
            receive(payload("diff", true));

            assertThat(jdbcTemplate.queryForMap(
                            "SELECT author_id, body FROM pull_request_review_comment WHERE native_id=?",
                            NATIVE_MR_NOTE_ID))
                    .as("after a redelivery")
                    .containsEntry("author_id", null)
                    .containsEntry("body", null);
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewCommentAuthorCorrected.class, savedRepo.getId()))
                    .as("a redelivery publishes no second correction")
                    .isEmpty();
        }

        /**
         * The writer locks the note before it reads the erasure, on the issue and diff-note webhooks and on the note sync.
         * An erasure that holds the row when a write arrives makes the write wait, and the write then sees it: it writes
         * no words and publishes nothing about the note (#6206).
         */
        @ParameterizedTest
        @ValueSource(strings = {"issue", "diff", "sync"})
        void shouldSeeAnErasureThatHoldsTheNoteWhileTheWriteWaits(String path) throws Exception {
            boolean diff = "diff".equals(path);
            receive(payload(diff ? "diff" : "issue", false));
            String table = diff ? "pull_request_review_comment" : "issue_comment";
            long row = Objects.requireNonNull(jdbcTemplate.queryForObject(
                    "SELECT id FROM " + table + " WHERE native_id=?",
                    Long.class,
                    diff ? NATIVE_MR_NOTE_ID : NATIVE_NOTE_ID));
            eventListener.clear();
            CountDownLatch locked = new CountDownLatch(1);
            CompletableFuture<@Nullable Boolean> erasure =
                    CompletableFuture.supplyAsync(() -> transactionTemplate.execute(status -> {
                        jdbcTemplate.queryForObject(
                                "SELECT id FROM " + table + " WHERE id=? FOR UPDATE", Long.class, row);
                        restrict(NATIVE_USER_ID);
                        jdbcTemplate.update(
                                "UPDATE " + table + " SET author_id=NULL, body=NULL" + (diff ? ", review_id=NULL" : "")
                                        + " WHERE id=?",
                                row);
                        locked.countDown();
                        return awaitLockWaiter();
                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            switch (path) {
                case "sync" -> syncNote();
                case "diff" -> receive(payload("diff", true));
                default -> receive(payload("issue", true));
            }

            assertThat(erasure.get(10, TimeUnit.SECONDS))
                    .as("the write waited for the row lock")
                    .isTrue();
            assertThat(jdbcTemplate.queryForMap("SELECT author_id, body FROM " + table + " WHERE id=?", row))
                    .containsEntry("author_id", null)
                    .containsEntry("body", null);
            Long repositoryId = savedRepo.getId();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, repositoryId))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentAuthorCorrected.class, repositoryId))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewCommentEdited.class, repositoryId))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewCommentAuthorCorrected.class, repositoryId))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"issue", "mergeRequest", "diff"})
        void shouldNotStoreANoteAgainThatGitLabDeleted(String path) throws Exception {
            deleteOnGitLab("issue".equals(path) ? NATIVE_NOTE_ID : NATIVE_MR_NOTE_ID);

            receive(payload(path, false));
            receive(payload(path, true));

            assertThat(rowsOf("issue_comment", "issue_id", savedIssue)).isZero();
            assertThat(rowsOf("issue_comment", "issue_id", savedPr)).isZero();
            assertThat(rowsOf("pull_request_review_comment", "pull_request_id", savedPr))
                    .isZero();
            assertThat(rowsOf("pull_request_review_thread", "pull_request_id", savedPr))
                    .isZero();
            assertThat(rowsOf("pull_request_review", "pull_request_id", savedPr))
                    .isZero();
        }

        @ParameterizedTest
        @ValueSource(strings = {"issue", "mergeRequest", "diff"})
        void shouldNotStoreTheErasedParentOfALateNoteAgain(String path) throws Exception {
            boolean onIssue = "issue".equals(path);
            Issue parent = onIssue ? savedIssue : savedPr;
            var erased = DeletedIssuesFixture.found(parent);
            transactionTemplate.executeWithoutResult(status -> deletedIssues.erase(
                    workspaceId,
                    savedRepo,
                    IdentityProviderType.GITLAB,
                    onIssue ? DeletedItemKind.ISSUE : DeletedItemKind.MERGE_REQUEST,
                    erased));

            receive(payload(path, false));

            assertThat(jdbcTemplate.queryForList(
                            "SELECT native_id FROM issue WHERE repository_id = ?", Long.class, savedRepo.getId()))
                    .containsExactly((onIssue ? savedPr : savedIssue).getNativeId());
            for (String table : List.of("issue_comment", "pull_request_review_comment")) {
                assertThat(jdbcTemplate.queryForList(
                                "SELECT native_id FROM " + table + " WHERE native_id IN (?, ?)",
                                Long.class,
                                NATIVE_NOTE_ID,
                                NATIVE_MR_NOTE_ID))
                        .isEmpty();
            }
        }

        /** The issue note as a sync reads it, under its author, in the transaction a sync page runs in. */
        private void syncNote() {
            var note = new GitLabIssueCommentProcessor.SyncNoteData(
                    NATIVE_NOTE_ID,
                    "Words from the sync",
                    FIXTURE_NOTE_URL,
                    "gid://gitlab/User/" + NATIVE_USER_ID,
                    FIXTURE_AUTHOR_LOGIN,
                    "Author",
                    null,
                    null,
                    false,
                    "2026-01-31T18:27:14Z",
                    "2026-02-02T10:00:00Z");
            transactionTemplate.executeWithoutResult(status -> issueCommentProcessor.processFromSync(
                    note,
                    issueRepository.findById(savedIssue.getId()).orElseThrow(),
                    Objects.requireNonNull(savedProvider.getId()),
                    workspaceId,
                    null,
                    CommentRead.UNCONFIRMED));
        }

        /**
         * Waits until another session waits for a lock that this transaction holds. A timeout rolls this transaction back
         * and fails the test.
         */
        private boolean awaitLockWaiter() {
            Integer holder = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> Objects.requireNonNullElse(
                                    jdbcTemplate.queryForObject(
                                            "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                                            Long.class,
                                            holder),
                                    0L)
                            > 0);
            return true;
        }

        private void restrict(long nativeId) {
            jdbcTemplate.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                            + " VALUES (?,?,?,'','ERASED')",
                    UUID.randomUUID(),
                    savedProvider.getId(),
                    Long.toString(nativeId));
        }

        private void fact(long workspace, long actor, long commentId) {
            jdbcTemplate.update(
                    """
                    INSERT INTO activity_event(id,event_key,event_type,occurred_at,actor_id,workspace_id,repository_id,target_type,target_id)
                    VALUES (?,?,'COMMENT_CREATED',?,?,?,?,'issue_comment',?)
                    """,
                    UUID.randomUUID(),
                    "seeded:" + workspace + ":" + commentId,
                    Timestamp.from(Instant.parse("2026-01-31T18:27:14Z")),
                    actor,
                    workspace,
                    savedRepo.getId(),
                    commentId);
        }

        /** A delivery of {@code payload}, handled in the transaction a delivery runs in. */
        private void receive(ObjectNode payload) {
            GitLabNoteEventDTO event = objectMapper.treeToValue(payload, GitLabNoteEventDTO.class);
            transactionTemplate.executeWithoutResult(status -> handleOnRoute(event));
        }

        /** A note fixture on an issue, on a merge request, or on a merge request's diff. */
        private ObjectNode payload(String path, boolean edit) throws IOException {
            String fixture =
                    ("issue".equals(path) ? "note.issue." : "note.mergerequest.") + (edit ? "update" : "create");
            ObjectNode payload = (ObjectNode) objectMapper.readTree(
                    new ClassPathResource("gitlab/" + fixture + ".json").getContentAsString(StandardCharsets.UTF_8));
            if ("diff".equals(path)) {
                ObjectNode attributes = (ObjectNode) payload.get("object_attributes");
                attributes.put("type", "DiffNote");
                ObjectNode position = attributes.putObject("position");
                position.put("position_type", "text");
                position.put("new_path", "src/auth.ts");
                position.put("old_path", "src/auth.ts");
                position.put("new_line", 12);
                position.put("base_sha", "a".repeat(40));
                position.put("start_sha", "a".repeat(40));
                position.put("head_sha", "b".repeat(40));
            }
            return payload;
        }

        private @Nullable String storedNoteAuthor(String path) {
            long providerId = Objects.requireNonNull(savedProvider.getId());
            return transactionTemplate.execute(status -> {
                User author = switch (path) {
                    case "issue" ->
                        commentRepository
                                .findByNativeIdAndProviderId(NATIVE_NOTE_ID, providerId)
                                .orElseThrow()
                                .getAuthor();
                    case "mergeRequest" ->
                        commentRepository
                                .findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId)
                                .orElseThrow()
                                .getAuthor();
                    default ->
                        reviewCommentRepository
                                .findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId)
                                .orElseThrow()
                                .getAuthor();
                };
                return author == null ? null : author.getLogin();
            });
        }
    }

    @ParameterizedTest
    @CsvSource({"true, NONE, INTERNAL", "false, NONE, INTERNAL", "true, REFUSED, REFUSED", "false, REFUSED, REFUSED"})
    void shouldRecordAnInternalNoteWebhookWithoutClearingARefusal(
            boolean mergeRequest, UnstoredNotes before, UnstoredNotes after) throws Exception {
        long id = mergeRequest ? savedPr.getId() : savedIssue.getId();
        if (mergeRequest)
            assertThat(pullRequestRepository.recordMergeRequestDiscussion(workspaceId, id, true, before, null))
                    .isOne();
        else
            assertThat(issueRepository.recordIssueDiscussion(workspaceId, id, null, 0, before, null))
                    .isOne();
        String file = mergeRequest ? "note.mergerequest.create" : "note.issue.create";
        var payload = (ObjectNode) objectMapper.readTree(
                new ClassPathResource("gitlab/" + file + ".json").getContentAsString(StandardCharsets.UTF_8));
        ((ObjectNode) payload.get("object_attributes")).put("internal", true);

        handleOnRoute(objectMapper.treeToValue(payload, GitLabNoteEventDTO.class));

        assertThat(issueRepository.findById(id).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(after);
        assertThat(commentRepository.findAll()).isEmpty();
    }

    @Nested
    class ParentIdentity {

        @ParameterizedTest
        @ValueSource(strings = {"issue", "merge_request"})
        void shouldNotCreateAStubWhenAnotherNumberHoldsTheNativeId(String type) throws IOException {
            boolean issue = type.equals("issue");
            var payload = payload(issue ? "note.issue.create" : "note.mergerequest.create");
            int number = issue ? ISSUE_IID : MR_IID;
            int otherNumber = number + 100;
            ((ObjectNode) payload.get(type)).put("iid", otherNumber);

            deliver(payload);

            long id = issue ? savedIssue.getId() : savedPr.getId();
            assertThat(issueRepository.findById(id).orElseThrow().getNumber()).isEqualTo(number);
            var stub = issue
                    ? issueRepository.findByRepositoryIdAndNumber(savedRepo.getId(), otherNumber)
                    : pullRequestRepository.findByRepositoryIdAndNumber(savedRepo.getId(), otherNumber);
            assertThat(stub).isEmpty();
            assertThat(commentRepository.findByNativeIdAndProviderId(
                            issue ? NATIVE_NOTE_ID : NATIVE_MR_NOTE_ID, providerId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentEvent.class, savedRepo.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"issue", "merge_request"})
        void shouldIgnoreRepeatedNotesForAnotherItemAtTheNumber(String type) throws IOException {
            boolean issue = type.equals("issue");
            var payload = payload(issue ? "note.issue.create" : "note.mergerequest.create");
            long other = (issue ? NATIVE_ISSUE_ID : NATIVE_MR_ID) + 1;
            ((ObjectNode) payload.get(type)).put("id", other);
            var note = (ObjectNode) payload.get("object_attributes");
            note.put("noteable_id", other);
            deliver(payload);
            deliver(payload);
            note.put("internal", true);
            deliver(payload);

            long id = issue ? savedIssue.getId() : savedPr.getId();
            var stored = issueRepository.findById(id).orElseThrow();
            assertThat(stored.getDiscussionUnstoredNotes()).isNull();
            assertThat(commentRepository.findByNativeIdAndProviderId(
                            issue ? NATIVE_NOTE_ID : NATIVE_MR_NOTE_ID, providerId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentEvent.class, savedRepo.getId()))
                    .isEmpty();
        }

        @ParameterizedTest
        @CsvSource({
            "merge_request,id",
            "merge_request,iid",
            "merge_request,target_project_id",
            "project,id",
            "object_attributes,noteable_id",
            "object_attributes,project_id",
            "object_attributes,noteable_type"
        })
        void shouldNotGuessTheParentOfAnIncompleteCommand(String object, String field) throws IOException {
            registerMergeRequest();
            var payload = command();
            ((ObjectNode) payload.get(object)).remove(field);
            deliver(payload);
            assertNoCommandOrComment();
        }

        @ParameterizedTest
        @CsvSource({
            "merge_request,id",
            "merge_request,target_project_id",
            "object_attributes,noteable_id",
            "object_attributes,project_id",
            "project,id"
        })
        void shouldRefuseContradictoryParentIdentifiers(String object, String field) throws IOException {
            registerMergeRequest();
            var payload = command();
            ((ObjectNode) payload.get(object)).put(field, 999999L);
            deliver(payload);
            assertNoCommandOrComment();
        }

        @Test
        void shouldNotAttachAnOldCommandOrItsDiffThreadToAnotherMergeRequest() throws IOException {
            registerMergeRequest();
            var payload = command();
            ((ObjectNode) payload.get("merge_request")).put("id", NATIVE_MR_ID + 1);
            var note = (ObjectNode) payload.get("object_attributes");
            note.put("noteable_id", NATIVE_MR_ID + 1);
            deliver(payload);
            note.put("type", "DiffNote");
            note.putObject("position").put("new_path", "file.java").put("new_line", 1);
            deliver(payload);

            assertNoCommandOrComment();
            assertThat(reviewCommentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId()))
                    .isEmpty();
            assertThat(threadRepository.findByNativeIdAndProviderId(InlineDiscussions.THREAD_NATIVE_ID, providerId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewEvent.class, savedRepo.getId()))
                    .isEmpty();
        }

        @Test
        void shouldNotPublishACommandWhenItsNoteAlreadyBelongsToAnIssue() throws IOException {
            registerMergeRequest();
            handleOnRoute(loadPayload("note.issue.create"));
            var payload = command();
            var note = (ObjectNode) payload.get("object_attributes");
            note.put("id", NATIVE_NOTE_ID);
            deliver(payload);
            note.put("type", "DiffNote");
            note.putObject("position").put("new_path", "file.java").put("new_line", 1);
            deliver(payload);

            assertThat(commands()).isEmpty();
            assertThat(reviewCommentRepository.findByNativeIdAndProviderId(NATIVE_NOTE_ID, providerId()))
                    .isEmpty();
            var comment = commentRepository
                    .findByNativeIdAndProviderId(NATIVE_NOTE_ID, providerId())
                    .orElseThrow();
            assertThat(comment.getBody()).isEqualTo(FIXTURE_NOTE_BODY);
            assertThat(Objects.requireNonNull(comment.getIssue()).getId()).isEqualTo(savedIssue.getId());
        }

        @Test
        void shouldWithholdCommandsWhileTheParentIsDeleted() throws IOException {
            registerMergeRequest();
            assertThat(issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                            savedRepo.getId(), List.of(MR_IID), Instant.now()))
                    .isOne();
            deliver(command());
            assertNoCommandOrComment();
            assertThat(pullRequestRepository
                            .findById(savedPr.getId())
                            .orElseThrow()
                            .getDeletedAt())
                    .isNotNull();
        }

        @Test
        void shouldPublishForTheAdmittedWorkspaceItemAndOriginalActor() throws IOException {
            long itemId = registerMergeRequest();
            var payload = command();
            ((ObjectNode) payload.get("merge_request")).put("source_project_id", 999999L);
            deliver(payload);

            assertThat(commands()).singleElement().satisfies(command -> {
                assertThat(command.itemId()).isEqualTo(itemId);
                assertThat(command.providerId()).isEqualTo(providerId());
                assertThat(command.authorNativeId()).isEqualTo(NATIVE_USER_ID);
                assertThat(command.commentId()).isEqualTo(NATIVE_MR_NOTE_ID);
            });
        }

        @Test
        void shouldStoreTheNoteAndItsCommandTogetherWhenTheFirstAttemptFailsAtTheCommand() throws IOException {
            registerMergeRequest();
            try (var _ = new RefusedPublication(BotCommandReceivedEvent.class)) {
                assertThatThrownBy(() -> deliver(command())).hasStackTraceContaining("refused by a test");
            }
            assertNoCommandOrComment();

            deliver(command());

            assertThat(commands()).hasSize(1);
            assertThat(commentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId()))
                    .isPresent();
        }

        @Test
        void shouldNotAskForAReviewAfterALaterEditRemovedTheCommand() throws IOException {
            registerMergeRequest();
            handleOnRoute(loadPayload("note.mergerequest.update"));
            deliver(command());
            assertThat(commands()).isEmpty();
            assertThat(commentRepository
                            .findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId())
                            .orElseThrow()
                            .getBody())
                    .isEqualTo(FIXTURE_MR_NOTE_UPDATED_BODY);
        }

        @Test
        void shouldNotTakeANativeIdFromAnotherGitLabInstance() throws IOException {
            var other = gitProviderRepository
                    .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://other.example.com")
                    .orElseGet(() -> gitProviderRepository.save(
                            new IdentityProvider(IdentityProviderType.GITLAB, "https://other.example.com")));
            transactionTemplate.executeWithoutResult(status -> issueRepository
                    .findById(savedIssue.getId())
                    .orElseThrow()
                    .setProviderId(Objects.requireNonNull(other.getId())));
            handleOnRoute(loadPayload("note.issue.create"));
            assertThat(commentRepository.findByNativeIdAndProviderId(NATIVE_NOTE_ID, providerId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentEvent.class, savedRepo.getId()))
                    .isEmpty();
        }

        @Test
        void shouldKeepAnIssueAndMergeRequestWithTheSameNumberAndNativeIdSeparate() throws IOException {
            var payload = payload("note.issue.create");
            ((ObjectNode) payload.get("issue")).put("id", NATIVE_MR_ID).put("iid", MR_IID);
            ((ObjectNode) payload.get("object_attributes")).put("noteable_id", NATIVE_MR_ID);
            deliver(payload);
            handleOnRoute(loadPayload("note.mergerequest.create"));

            var issue = issueRepository
                    .findByRepositoryIdAndNumber(savedRepo.getId(), MR_IID)
                    .orElseThrow();
            assertThat(issue.getId()).isNotEqualTo(savedPr.getId());
            assertThat(issue.getNativeId()).isEqualTo(NATIVE_MR_ID);
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, savedRepo.getId()))
                    .extracting(ScmDomainEvent.CommentCreated::issueId)
                    .containsExactly(issue.getId(), savedPr.getId());
        }

        private long providerId() {
            return Objects.requireNonNull(savedProvider.getId());
        }

        private long registerMergeRequest() {
            var repository = items.importRoot(
                    new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, savedRepo.getId(), null, null),
                    connectionId);
            return items.upsert(new ItemRegistration(
                            workspaceId, ScmItemEvents.PULL_REQUEST, savedPr.getId(), repository.itemId(), null))
                    .itemId();
        }

        private List<BotCommandReceivedEvent> commands() {
            return eventListener.of(BotCommandReceivedEvent.class, BotCommandReceivedEvent::workspaceId, workspaceId);
        }

        private void assertNoCommandOrComment() {
            assertThat(commands()).isEmpty();
            assertThat(commentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId()))
                    .isEmpty();
        }

        private ObjectNode command() throws IOException {
            var payload = payload("note.mergerequest.create");
            ((ObjectNode) payload.get("object_attributes")).put("note", "/hephaestus review");
            return payload;
        }

        private void deliver(ObjectNode payload) {
            handleOnRoute(objectMapper.treeToValue(payload, GitLabNoteEventDTO.class));
        }
    }

    private ObjectNode payload(String fixture) throws IOException {
        return (ObjectNode)
                objectMapper.readTree(new ClassPathResource("gitlab/" + fixture + ".json").getContentAsByteArray());
    }

    @Nested
    class SkippedNotes {

        @ParameterizedTest
        @ValueSource(strings = {"note.system", "note.confidential.issue.create", "note.commit.create"})
        void shouldSkipTheNoteWhenItIsASystemConfidentialOrCommitNote(String payload) throws Exception {
            GitLabNoteEventDTO note = loadPayload(payload);
            handleOnRoute(note);

            long nativeId = Objects.requireNonNull(note.objectAttributes()).id();
            assertThat(commentRepository.findByNativeIdAndProviderId(
                            nativeId, Objects.requireNonNull(savedProvider.getId())))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, savedRepo.getId()))
                    .isEmpty();
        }
    }

    // A person's request for changes comes from their system note; detailed_merge_status describes the whole merge
    // request.
    @Nested
    class ReviewDecisions {

        private static final long APPROVAL_NATIVE_ID =
                GitLabMergeRequestReadiness.generateApprovalNativeId(NATIVE_MR_ID, NATIVE_USER_ID);

        @BeforeEach
        void approveAsTheCommenter() {
            String head = "b".repeat(40);
            transactionTemplate.executeWithoutResult(status -> pullRequestRepository
                    .findById(savedPr.getId())
                    .orElseThrow()
                    .setHeadRefOid(head));
            PullRequest stored = pullRequestRepository.findById(savedPr.getId()).orElseThrow();
            var approver = new GitLabMergeRequestProcessor.SyncUserData(
                    "gid://gitlab/User/" + NATIVE_USER_ID,
                    FIXTURE_AUTHOR_LOGIN,
                    FIXTURE_AUTHOR_LOGIN,
                    null,
                    null,
                    null,
                    null);
            var facts = new GitLabMergeRequestReadinessReader.Facts(
                    Objects.requireNonNull(savedRepo.getNativeId()),
                    NATIVE_MR_ID,
                    "opened",
                    Objects.requireNonNull(stored.getUpdatedAt()),
                    head,
                    true,
                    "mergeable",
                    true,
                    GitLabHeadPipeline.NOT_CAPTURED,
                    List.of(),
                    List.of(approver),
                    GitLabMergeRequestReadinessReader.Merge.UNKNOWN,
                    null);
            assertThat(mergeRequestReadiness.applyReadiness(
                            savedRepo,
                            MR_IID,
                            facts,
                            Instant.now(),
                            ProcessingContext.forSync(null, savedRepo, IdentityProviderType.GITLAB)))
                    .isTrue();
            assertThat(reviewState(APPROVAL_NATIVE_ID)).isEqualTo(PullRequestReview.State.APPROVED);
            eventListener.clear();
        }

        @Test
        void shouldKeepAnApprovalWhenTheApproverCommentsWhileSomeoneElseRequestsChanges() throws Exception {
            receive(whileChangesAreRequested("note.mergerequest.create", attributes -> {}));

            assertThat(reviewState(APPROVAL_NATIVE_ID)).isEqualTo(PullRequestReview.State.APPROVED);
            assertThat(reviewStatesOf(FIXTURE_AUTHOR_LOGIN)).doesNotContain(PullRequestReview.State.CHANGES_REQUESTED);
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewSubmitted.class, savedRepo.getId()))
                    .isEmpty();
        }

        @Test
        void shouldKeepAnApprovalWhenTheApproverCommentsOnTheDiffWhileSomeoneElseRequestsChanges() throws Exception {
            receive(whileChangesAreRequested("note.mergerequest.create", attributes -> {
                attributes.put("type", "DiffNote");
                attributes.put("discussion_id", "6a9c1750b37d513a43987b574953fceb50b03ce7");
                ObjectNode position = attributes.putObject("position");
                position.put("position_type", "text");
                position.put("new_path", "src/auth.ts");
                position.put("old_path", "src/auth.ts");
                position.put("new_line", 12);
                position.put("base_sha", "a".repeat(40));
                position.put("start_sha", "a".repeat(40));
                position.put("head_sha", "b".repeat(40));
            }));

            assertThat(reviewState(APPROVAL_NATIVE_ID)).isEqualTo(PullRequestReview.State.APPROVED);
            assertThat(reviewStatesOf(FIXTURE_AUTHOR_LOGIN)).doesNotContain(PullRequestReview.State.CHANGES_REQUESTED);
        }

        @Test
        void shouldNotChangeAReviewDecisionForAnotherMergeRequestAtTheNumber() throws IOException {
            setReviewDecision(ReviewDecision.APPROVED);
            var payload = payload("note.mergerequest.system.requested_changes");
            ((ObjectNode) payload.get("merge_request")).put("id", NATIVE_MR_ID + 1);
            ((ObjectNode) payload.get("object_attributes")).put("noteable_id", NATIVE_MR_ID + 1);
            receive(objectMapper.treeToValue(payload, GitLabNoteEventDTO.class));

            long nativeId = GitLabReviewReconciler.generateChangesRequestedNativeId(
                    "gid://gitlab/Note/4538603", NATIVE_USER_ID);
            assertThat(reviewState(nativeId)).isNull();
            assertThat(reviewDecision()).isEqualTo(ReviewDecision.APPROVED);
            assertThat(reviewState(APPROVAL_NATIVE_ID)).isEqualTo(PullRequestReview.State.APPROVED);
        }

        @Test
        void shouldRecordTheRequestForChangesItsSystemNoteNames() throws Exception {
            setReviewDecision(ReviewDecision.APPROVED);

            receive(loadPayload("note.mergerequest.system.requested_changes"));

            long nativeId = GitLabReviewReconciler.generateChangesRequestedNativeId(
                    "gid://gitlab/Note/4538603", NATIVE_USER_ID);
            assertThat(reviewState(nativeId)).isEqualTo(PullRequestReview.State.CHANGES_REQUESTED);
            assertThat(reviewState(APPROVAL_NATIVE_ID))
                    .as("the note does not replace the native approval snapshot")
                    .isEqualTo(PullRequestReview.State.APPROVED);
            assertThat(reviewDecision())
                    .as("one person's decision changed, so the stored decision no longer stands")
                    .isNull();

            setReviewDecision(ReviewDecision.CHANGES_REQUESTED);
            receive(loadPayload("note.mergerequest.system.requested_changes"));

            assertThat(reviewDecision())
                    .as("a redelivered note changes no one's decision, so it leaves a newer" + " sync's standing")
                    .isEqualTo(ReviewDecision.CHANGES_REQUESTED);
        }

        /** Handles {@code event} in the transaction a delivery runs in. */
        private void receive(GitLabNoteEventDTO event) {
            transactionTemplate.executeWithoutResult(status -> handleOnRoute(event));
        }

        private GitLabNoteEventDTO whileChangesAreRequested(String fixture, Consumer<ObjectNode> attributes)
                throws IOException {
            ObjectNode payload = (ObjectNode) objectMapper.readTree(
                    new ClassPathResource("gitlab/" + fixture + ".json").getContentAsString(StandardCharsets.UTF_8));
            ((ObjectNode) payload.get("merge_request")).put("detailed_merge_status", "requested_changes");
            attributes.accept((ObjectNode) payload.get("object_attributes"));
            return objectMapper.treeToValue(payload, GitLabNoteEventDTO.class);
        }

        private PullRequestReview.@Nullable State reviewState(long nativeId) {
            return reviewRepository
                    .findByNativeIdAndProviderId(nativeId, Objects.requireNonNull(savedProvider.getId()))
                    .map(PullRequestReview::getState)
                    .orElse(null);
        }

        private List<PullRequestReview.State> reviewStatesOf(String login) {
            return Objects.requireNonNull(transactionTemplate.execute(status -> reviewRepository.findAll().stream()
                    .filter(review -> review.getPullRequest() != null
                            && review.getPullRequest().getId().equals(savedPr.getId()))
                    .filter(review -> review.getAuthor() != null
                            && login.equals(review.getAuthor().getLogin()))
                    .map(PullRequestReview::getState)
                    .toList()));
        }

        private @Nullable ReviewDecision reviewDecision() {
            return pullRequestRepository.findById(savedPr.getId()).orElseThrow().getReviewDecision();
        }

        private void setReviewDecision(ReviewDecision decision) {
            transactionTemplate.executeWithoutResult(status -> pullRequestRepository
                    .findById(savedPr.getId())
                    .orElseThrow()
                    .setReviewDecision(decision));
        }
    }

    @Nested
    class InlineDiscussions {

        private static final String DISCUSSION_ID = "7c831f954579a554aefcbfbd5a50dd77cfeb9521";
        private static final String DISCUSSION_GID = "gid://gitlab/Discussion/" + DISCUSSION_ID;
        private static final long THREAD_NATIVE_ID =
                GitLabPullRequestReviewThreadProcessor.deterministicNativeId(DISCUSSION_GID);
        private static final String OTHER_GID = "gid://gitlab/Discussion/" + "0".repeat(40);
        private static final Instant RESOLVED_AT = Instant.parse("2026-02-01T10:00:00Z");
        private static final long NATIVE_TUTOR_ID = 99_001L;
        /** The last commit of the merge request in the recorded note events. */
        private static final String HOOK_HEAD = "11499a581bf88090fa5e0abbf6d73e10e6fb56a7";

        @Test
        void shouldRecordNoSubmittedReviewForAPlainNote() throws Exception {
            setHead(HOOK_HEAD);

            handleOnRoute(loadPayload("note.mergerequest.create"));

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, savedRepo.getId()))
                    .hasSize(1);
            assertThat(submittedReviews()).isEmpty();
        }

        @Test
        void shouldRecordTheReviewOfADiffNoteOnceAtTheCommitItWasWrittenOn() throws Exception {
            setHead(HOOK_HEAD);

            receiveDiffNote(
                    attributes -> attributes.putObject("original_position").put("head_sha", "c".repeat(40)));

            var recorded = submittedReviews();
            assertThat(recorded)
                    .singleElement()
                    .satisfies(event -> assertThat((String) event.get("item_version"))
                            .startsWith("scm.pull_request_review:v1:" + "a".repeat(40) + ":" + HOOK_HEAD + ":"
                                    + "c".repeat(40) + ":"));

            // The note is edited and read again after a push. It is still the review of its first commit.
            setHead("d".repeat(40));
            receiveDiffNote(attributes -> attributes.put("action", "update"));
            sync(false);
            sync(false);

            assertThat(submittedReviews()).isEqualTo(recorded);
        }

        @Test
        void shouldGiveAReviewNoVersionWhileTheStoredHeadIsNotTheHeadOfItsEvent() throws Exception {
            setHead("d".repeat(40));
            var refused = meters.counter(
                    CoreMetrics.PRACTICE_REVIEW_REFUSED, "phase", "submission", "reason", "EVENT_HEAD_NOT_STORED");
            double before = refused.count();

            receiveDiffNote(
                    attributes -> attributes.putObject("original_position").put("head_sha", HOOK_HEAD));
            receiveDiffNote(attributes -> attributes.put("action", "update"));

            assertWithheldOnce();
            assertThat(refused.count() - before).isEqualTo(1);
        }

        @Test
        void shouldGiveAReviewNoVersionFromAPositionThatMovedWithTheDiff() throws Exception {
            setHead(HOOK_HEAD);

            receiveDiffNote();

            assertWithheldOnce();
        }

        /** An empty value is an event without the field. */
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "",
                    "null",
                    "\"11499a581bf88090fa5e0abbf6d73e10e6fb56a7\"",
                    "[]",
                    "{}",
                    "{\"head_sha\": null}",
                    "{\"head_sha\": {\"id\": \"11499a581bf88090fa5e0abbf6d73e10e6fb56a7\"}}",
                    "{\"head_sha\": \"main\"}",
                })
        void shouldStoreTheCommentAndGiveItsReviewNoVersionWhenTheEventNamesNoFirstCommit(String originalPosition)
                throws Exception {
            setHead(HOOK_HEAD);

            receiveDiffNote(attributes -> {
                if (originalPosition.isEmpty()) attributes.remove("original_position");
                else attributes.set("original_position", objectMapper.readTree(originalPosition));
            });

            assertThat(comment().getReview()).isNotNull();
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(commit_id) FROM pull_request_review WHERE pull_request_id = ?",
                            Long.class,
                            savedPr.getId()))
                    .isZero();
            assertWithheldOnce();
        }

        @Test
        void shouldRecordAReviewThatOnlyTheSyncReadOnceAndWithoutAVersion() {
            sync(false);
            sync(false);

            assertWithheldOnce();
        }

        /** Retention deletes an event that no review names. A workspace that monitors the project later has none. */
        @Test
        void shouldGiveALaterReportOfAReviewNoVersionWhenTheWorkspaceHasNoEventOfIt() throws Exception {
            setHead(HOOK_HEAD);
            receiveDiffNote(
                    attributes -> attributes.putObject("original_position").put("head_sha", HOOK_HEAD));
            assertThat(submittedReviews())
                    .singleElement()
                    .satisfies(event -> assertThat(event.get("item_version")).isNotNull());

            deleteSubmittedReviews();
            sync(false);
            assertWithheldOnce();

            deleteSubmittedReviews();
            receiveDiffNote(attributes -> attributes.put("action", "update"));
            assertWithheldOnce();
        }

        private void deleteSubmittedReviews() {
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "DELETE FROM review_occasion WHERE name='scm.pull_request_review.submitted' AND workspace_id=?",
                            workspaceId);
            assertThat(jdbcTemplate.update(
                            "DELETE FROM item_event"
                                    + " WHERE name = 'scm.pull_request_review.submitted' AND workspace_id = ?",
                            workspaceId))
                    .isOne();
        }

        private void assertWithheldOnce() {
            assertThat(submittedReviews()).singleElement().satisfies(event -> {
                assertThat(event.get("item_version")).isNull();
                assertThat(event.get("state")).isEqualTo("WITHHELD");
                assertThat(event.get("reason")).isEqualTo("OCCASION_EVIDENCE_UNAVAILABLE");
            });
        }

        private void setHead(String head) {
            transactionTemplate.executeWithoutResult(status -> pullRequestRepository
                    .findById(savedPr.getId())
                    .orElseThrow()
                    .setHeadRefOid(head));
        }

        private List<Map<String, @Nullable Object>> submittedReviews() {
            return PostgreSQLTestContainer.ownerJdbc()
                    .queryForList(
                            "SELECT id, item_version, state, reason FROM review_occasion"
                                    + " WHERE name = 'scm.pull_request_review.submitted' AND workspace_id = ?",
                            workspaceId);
        }

        @Test
        void shouldResolveAndReopenTheThreadItsDiffNoteWebhookStoredWhenTheDiscussionIsRead() throws Exception {
            receiveDiffNote();
            PullRequestReviewThread stored = thread();
            assertThat(stored.getNodeId()).isEqualTo(DISCUSSION_GID);
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            Long commentId = comment().getId();

            sync(true);

            PullRequestReviewThread resolved = thread();
            assertThat(resolved.getId()).isEqualTo(stored.getId());
            assertThat(resolved.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            assertThat(resolved.getResolvedAt()).isEqualTo(RESOLVED_AT);
            assertThat(resolverLogin()).isEqualTo("tutor");
            assertThat(comment().getId()).isEqualTo(commentId);
            assertThat(commentThreadId()).isEqualTo(stored.getId());
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewThreadResolved.class, savedRepo.getId()))
                    .hasSize(1);

            sync(false);

            PullRequestReviewThread reopened = thread();
            assertThat(reopened.getId()).isEqualTo(stored.getId());
            assertThat(reopened.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(reopened.getResolvedAt()).isNull();
            assertThat(resolverLogin()).isNull();
            assertThat(commentThreadId()).isEqualTo(stored.getId());
            assertThat(eventListener.inRepository(ScmDomainEvent.ReviewThreadUnresolved.class, savedRepo.getId()))
                    .hasSize(1);
        }

        /** A thread a diff note webhook stored before webhooks carried the discussion's GID. */
        @Test
        void shouldCompleteAndResolveAThreadStoredWithoutItsDiscussionsGid() throws Exception {
            receiveDiffNote();
            jdbcTemplate.update("UPDATE pull_request_review_thread SET node_id = NULL WHERE id = ?", thread().getId());

            sync(true);

            PullRequestReviewThread stored = thread();
            assertThat(stored.getNodeId()).isEqualTo(DISCUSSION_GID);
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            assertThat(commentThreadId()).isEqualTo(stored.getId());
        }

        @Test
        void shouldNameWhoResolvedTheDiscussionLastAndKeepThemWhenAReadNamesNobody() throws Exception {
            receiveDiffNote();
            sync(true);
            Instant later = RESOLVED_AT.plusSeconds(3600);

            syncPages(onePage(resolvedBy(user(NATIVE_USER_ID, FIXTURE_AUTHOR_LOGIN), later)));

            assertThat(resolverLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
            assertThat(thread().getResolvedAt()).isEqualTo(later);

            syncPages(onePage(resolvedBy(null, later)));

            assertThat(resolverLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
            assertThat(thread().getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
        }

        @Test
        void shouldKeepTheResolutionWhenTheReadDoesNotSayIt() throws Exception {
            receiveDiffNote();
            sync(true);

            sync(null);

            PullRequestReviewThread stored = thread();
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            assertThat(stored.getResolvedAt()).isEqualTo(RESOLVED_AT);
            assertThat(resolverLogin()).isEqualTo("tutor");
        }

        @Test
        void shouldKeepOneThreadWhenTheDiscussionIsReadBeforeItsDiffNoteWebhook() throws Exception {
            sync(false);
            PullRequestReviewThread read = thread();
            assertThat(read.getNodeId()).isEqualTo(DISCUSSION_GID);

            receiveDiffNote();

            assertThat(thread().getId()).isEqualTo(read.getId());
            assertThat(commentThreadId()).isEqualTo(read.getId());
        }

        @Test
        void shouldNotLetAnOlderReadUndoANewerSyncThatChangedNothing() throws Exception {
            receiveDiffNote();
            GitLabDiscussionSyncService.DiscussionRead older = Objects.requireNonNull(service(onePage(discussion(true)))
                    .readThreadResolutions(workspaceId, FIXTURE_REPO_FULL_NAME, MR_IID, NATIVE_MR_ID));

            sync(false);
            service(onePage(discussion(true))).applyThreadResolutions(savedRepo, MR_IID, older, workspaceId);

            assertThat(thread().getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(thread().getResolvedAt()).isNull();
            assertThat(discussionsObservedAt()).isAfter(older.requestedAt());
        }

        @Test
        void shouldNotLetAnOlderWebhookReadUndoANewerOneThatChangedNothing() throws Exception {
            receiveDiffNote();
            sync(true);
            GitLabDiscussionSyncService reader = service(onePage(discussion(false)));
            GitLabDiscussionSyncService.DiscussionRead older = Objects.requireNonNull(
                    reader.readThreadResolutions(workspaceId, FIXTURE_REPO_FULL_NAME, MR_IID, NATIVE_MR_ID));
            GitLabDiscussionSyncService.DiscussionRead newer = Objects.requireNonNull(service(onePage(discussion(true)))
                    .readThreadResolutions(workspaceId, FIXTURE_REPO_FULL_NAME, MR_IID, NATIVE_MR_ID));

            reader.applyThreadResolutions(savedRepo, MR_IID, newer, workspaceId);
            reader.applyThreadResolutions(savedRepo, MR_IID, older, workspaceId);

            assertThat(thread().getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            assertThat(discussionsObservedAt()).isEqualTo(newer.requestedAt());
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldKeepTheNewerReadOfADiscussionAnOlderSyncStoresLater(boolean newer) {
            GitLabDiscussionSyncService webhookRead = service(onePage(discussion(newer)));
            GitLabDiscussionSyncService olderSync = serviceRunningFirst(
                    () -> webhookRead.applyThreadResolutions(
                            savedRepo,
                            MR_IID,
                            Objects.requireNonNull(webhookRead.readThreadResolutions(
                                    workspaceId, FIXTURE_REPO_FULL_NAME, MR_IID, NATIVE_MR_ID)),
                            workspaceId),
                    onePage(discussion(!newer)));

            olderSync.syncDiscussionsForMergeRequest(workspaceId, savedRepo, MR_IID, savedPr);

            PullRequestReviewThread stored = thread();
            assertThat(stored.getState())
                    .isEqualTo(
                            newer ? PullRequestReviewThread.State.RESOLVED : PullRequestReviewThread.State.UNRESOLVED);
            assertThat(stored.getResolvedAt()).isEqualTo(newer ? RESOLVED_AT : null);
            assertThat(stored.getNodeId()).isEqualTo(DISCUSSION_GID);
            assertThat(commentThreadId()).isEqualTo(stored.getId());
        }

        @ParameterizedTest
        @ValueSource(strings = {"nodes", "hasNextPage"})
        void shouldRecordNoResolutionWhenTheLastPageIsNotWhole(String missing) {
            Map<String, @Nullable Object> last = page(List.of(), false, null);
            if ("nodes".equals(missing)) {
                last.put("nodes", null);
            } else {
                pageInfoOf(last).remove("hasNextPage");
            }

            syncPages(page(List.of(discussion(true)), true, "c1"), last);

            assertThat(thread().getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(thread().getResolvedAt()).isNull();
            assertThat(commentThreadId()).isEqualTo(thread().getId());
            assertThat(discussionsObservedAt()).isNull();
        }

        @Test
        void shouldReadOnPastAnEmptyPageThatSaysMoreFollow() throws Exception {
            receiveDiffNote();

            syncPages(page(List.of(), true, "c1"), page(List.of(discussion(true)), false, null));

            assertThat(thread().getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
        }

        @Test
        void shouldLinkNothingToAThreadOfAnotherMergeRequest() throws Exception {
            PullRequestReviewThread other = storeThread(anotherMergeRequest(), null);

            sync(true);
            receiveDiffNote();

            assertUntouched(other, null);
        }

        @Test
        void shouldLinkNothingToAThreadHoldingAnotherDiscussion() throws Exception {
            PullRequestReviewThread other = storeThread(savedPr, OTHER_GID);

            sync(true);
            receiveDiffNote();

            assertUntouched(other, OTHER_GID);
            assertThat(threadRepository.findByNodeIdAndProviderId(DISCUSSION_GID, providerId()))
                    .isEmpty();
        }

        @Test
        void shouldLinkNothingWhenTwoThreadsClaimTheDiscussion() throws Exception {
            PullRequestReviewThread byNative = storeThread(savedPr, null);
            PullRequestReviewThread byNode = new PullRequestReviewThread();
            byNode.setNativeId(THREAD_NATIVE_ID + 1);
            byNode.setNodeId(DISCUSSION_GID);
            byNode.setProviderId(Objects.requireNonNull(savedProvider.getId()));
            byNode.setPullRequest(savedPr);
            byNode.setState(PullRequestReviewThread.State.UNRESOLVED);
            byNode = threadRepository.save(byNode);

            sync(true);
            receiveDiffNote();

            assertUntouched(byNative, null);
            PullRequestReviewThread node =
                    threadRepository.findById(byNode.getId()).orElseThrow();
            assertThat(node.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
        }

        @Test
        void shouldNotTakeAThreadOfAnotherInstanceForThisOne() {
            IdentityProvider otherInstance = gitProviderRepository.save(
                    new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.other.example"));
            PullRequestReviewThread foreign = new PullRequestReviewThread();
            foreign.setNativeId(THREAD_NATIVE_ID);
            foreign.setNodeId(DISCUSSION_GID);
            foreign.setProviderId(Objects.requireNonNull(otherInstance.getId()));
            foreign.setPullRequest(anotherMergeRequest());
            foreign.setState(PullRequestReviewThread.State.UNRESOLVED);
            foreign = threadRepository.save(foreign);

            sync(true);

            assertThat(thread().getId()).isNotEqualTo(foreign.getId());
            assertThat(thread().getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            PullRequestReviewThread untouched =
                    threadRepository.findById(foreign.getId()).orElseThrow();
            assertThat(untouched.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(untouched.getResolvedAt()).isNull();
        }

        /** The stored {@code thread} still as stored, and no comment linked for the note. */
        private void assertUntouched(PullRequestReviewThread thread, @Nullable String nodeId) {
            PullRequestReviewThread stored =
                    threadRepository.findById(thread.getId()).orElseThrow();
            assertThat(stored.getNodeId()).isEqualTo(nodeId);
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(stored.getResolvedAt()).isNull();
            assertThat(reviewCommentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId()))
                    .isEmpty();
        }

        @Test
        void shouldStoreTheReplyWithoutItsRootWhenGitLabDeletedTheRoot() {
            long reply = NATIVE_MR_NOTE_ID + 1;
            deleteOnGitLab(NATIVE_MR_NOTE_ID);

            syncPages(onePage(withReply(discussion(false), reply)));

            assertThat(reviewCommentRepository.findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId()))
                    .isEmpty();
            assertThat(reviewCommentRepository.findByNativeIdAndProviderId(reply, providerId()))
                    .get()
                    .satisfies(stored -> assertThat(stored.getInReplyTo()).isNull());
        }

        @Test
        void shouldStoreNoThreadWhenGitLabDeletedTheOnlyNoteAfterTheRead() {
            deleteOnGitLab(NATIVE_MR_NOTE_ID);

            sync(true);

            assertThat(rowsOf("pull_request_review_thread", "pull_request_id", savedPr))
                    .isZero();
            assertThat(rowsOf("pull_request_review_comment", "pull_request_id", savedPr))
                    .isZero();
        }

        /** The discussion with a second note of the same author, which names no position, as GitLab lists a reply. */
        @SuppressWarnings("unchecked")
        private Map<String, @Nullable Object> withReply(Map<String, @Nullable Object> discussion, long noteId) {
            var notes = (Map<String, @Nullable Object>) Objects.requireNonNull(discussion.get("notes"));
            var root = ((List<Map<String, @Nullable Object>>) Objects.requireNonNull(notes.get("nodes"))).getFirst();
            Map<String, @Nullable Object> reply = new HashMap<>(root);
            reply.put("id", "gid://gitlab/DiffNote/" + noteId);
            reply.put("url", savedPr.getHtmlUrl() + "#note_" + noteId);
            reply.put("position", null);
            Map<String, @Nullable Object> both = new HashMap<>(notes);
            both.put("nodes", List.of(root, reply));
            Map<String, @Nullable Object> result = new HashMap<>(discussion);
            result.put("notes", both);
            return result;
        }

        private void receiveDiffNote() throws IOException {
            receiveDiffNote(attributes -> {});
        }

        private void receiveDiffNote(Consumer<ObjectNode> change) throws IOException {
            ObjectNode payload =
                    (ObjectNode) objectMapper.readTree(new ClassPathResource("gitlab/note.mergerequest.create.json")
                            .getContentAsString(StandardCharsets.UTF_8));
            ObjectNode attributes = (ObjectNode) payload.get("object_attributes");
            attributes.put("type", "DiffNote");
            attributes.put("discussion_id", DISCUSSION_ID);
            ObjectNode position = attributes.putObject("position");
            position.put("position_type", "text");
            position.put("new_path", "src/auth.ts");
            position.put("old_path", "src/auth.ts");
            position.put("new_line", 12);
            position.put("base_sha", "a".repeat(40));
            position.put("start_sha", "a".repeat(40));
            position.put("head_sha", "b".repeat(40));
            change.accept(attributes);
            GitLabNoteEventDTO event = objectMapper.treeToValue(payload, GitLabNoteEventDTO.class);
            transactionTemplate.executeWithoutResult(status -> handleOnRoute(event));
        }

        private void sync(@Nullable Boolean resolved) {
            syncPages(onePage(discussion(resolved)));
        }

        /** Runs the discussion sync of MR !2 over {@code pages}, answered in order. */
        @SafeVarargs
        private void syncPages(Map<String, @Nullable Object>... pages) {
            service(pages).syncDiscussionsForMergeRequest(workspaceId, savedRepo, MR_IID, savedPr);
        }

        /** The discussion sync, reading MR !2's discussions from {@code pages} in order. */
        @SafeVarargs
        private GitLabDiscussionSyncService service(Map<String, @Nullable Object>... pages) {
            AtomicInteger next = new AtomicInteger();
            GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);
            var client = ScriptedGraphQlClient.of(request -> {
                Map<String, @Nullable Object> page = pages[Math.min(next.getAndIncrement(), pages.length - 1)];
                return Mono.just(GraphQlResponses.of(
                        Map.of(
                                "project",
                                Map.of(
                                        "mergeRequest",
                                        Map.of(
                                                "id",
                                                "gid://gitlab/MergeRequest/" + NATIVE_MR_ID,
                                                "discussions",
                                                page))),
                        List.of()));
            });
            var grant = connections
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .orElseThrow()
                    .fencingToken();
            when(clients.forConnection(eq(workspaceId), eq(grant), any())).thenReturn(client);
            when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
            return new GitLabDiscussionSyncService(
                    clients,
                    graphQlResponseHandler,
                    threadProcessor,
                    reviewCommentProcessor,
                    issueCommentProcessor,
                    reviewReconciler,
                    gitLabProperties,
                    projectAdmission,
                    mock(PullRequestRepository.class));
        }

        @SafeVarargs
        private GitLabDiscussionSyncService serviceRunningFirst(
                Runnable first, Map<String, @Nullable Object>... pages) {
            AtomicInteger asked = new AtomicInteger();
            GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);
            AtomicInteger next = new AtomicInteger();
            var client = ScriptedGraphQlClient.of(request -> {
                if (asked.getAndIncrement() == 0) {
                    first.run();
                }
                Map<String, @Nullable Object> page = pages[Math.min(next.getAndIncrement(), pages.length - 1)];
                return Mono.just(GraphQlResponses.of(
                        Map.of(
                                "project",
                                Map.of(
                                        "mergeRequest",
                                        Map.of(
                                                "id",
                                                "gid://gitlab/MergeRequest/" + NATIVE_MR_ID,
                                                "discussions",
                                                page))),
                        List.of()));
            });
            var grant = connections
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .orElseThrow()
                    .fencingToken();
            when(clients.forConnection(eq(workspaceId), eq(grant), any())).thenReturn(client);
            when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
            return new GitLabDiscussionSyncService(
                    clients,
                    graphQlResponseHandler,
                    threadProcessor,
                    reviewCommentProcessor,
                    issueCommentProcessor,
                    reviewReconciler,
                    gitLabProperties,
                    projectAdmission,
                    mock(PullRequestRepository.class));
        }

        private Map<String, @Nullable Object> onePage(Map<String, @Nullable Object> discussion) {
            return page(List.of(discussion), false, null);
        }

        /** A page of MR !2's discussions connection. */
        private Map<String, @Nullable Object> page(
                List<Map<String, @Nullable Object>> nodes, boolean hasNextPage, @Nullable String endCursor) {
            assertVendorCouldReturn(
                    GITLAB, "GetMergeRequestDiscussions", "project.mergeRequest.discussions.nodes", nodes);
            Map<String, @Nullable Object> pageInfo = new HashMap<>();
            pageInfo.put("hasNextPage", hasNextPage);
            pageInfo.put("endCursor", endCursor);
            Map<String, @Nullable Object> page = new HashMap<>();
            page.put("pageInfo", pageInfo);
            page.put("nodes", nodes);
            return page;
        }

        @SuppressWarnings("unchecked")
        private Map<String, @Nullable Object> pageInfoOf(Map<String, @Nullable Object> page) {
            return (Map<String, @Nullable Object>) Objects.requireNonNull(page.get("pageInfo"));
        }

        private Map<String, @Nullable Object> discussion(@Nullable Boolean resolved) {
            return Boolean.TRUE.equals(resolved)
                    ? resolvedBy(user(NATIVE_TUTOR_ID, "tutor"), RESOLVED_AT)
                    : discussion(resolved, null, null);
        }

        private Map<String, @Nullable Object> resolvedBy(@Nullable Map<String, @Nullable Object> resolver, Instant at) {
            return discussion(true, resolver, at);
        }

        private Map<String, @Nullable Object> discussion(
                @Nullable Boolean resolved,
                @Nullable Map<String, @Nullable Object> resolver,
                @Nullable Instant resolvedAt) {
            Map<String, @Nullable Object> diffRefs = new HashMap<>();
            diffRefs.put("baseSha", "a".repeat(40));
            diffRefs.put("headSha", "b".repeat(40));
            diffRefs.put("startSha", "a".repeat(40));
            Map<String, @Nullable Object> position = new HashMap<>();
            position.put("filePath", "src/auth.ts");
            position.put("newPath", "src/auth.ts");
            position.put("oldPath", "src/auth.ts");
            position.put("newLine", 12);
            position.put("oldLine", null);
            position.put("positionType", "text");
            position.put("diffRefs", diffRefs);
            Map<String, @Nullable Object> note = new HashMap<>();
            note.put("id", "gid://gitlab/DiffNote/" + NATIVE_MR_NOTE_ID);
            note.put("body", FIXTURE_MR_NOTE_BODY);
            note.put("system", false);
            note.put("internal", false);
            note.put("url", savedPr.getHtmlUrl() + "#note_" + NATIVE_MR_NOTE_ID);
            note.put("position", position);
            note.put("author", user(NATIVE_USER_ID, FIXTURE_AUTHOR_LOGIN));
            note.put("createdAt", "2026-01-31T18:03:56Z");
            note.put("updatedAt", "2026-01-31T18:03:56Z");
            Map<String, @Nullable Object> notePage = new HashMap<>();
            notePage.put("hasNextPage", false);
            Map<String, @Nullable Object> discussion = new HashMap<>();
            discussion.put("id", DISCUSSION_GID);
            if (resolved != null) {
                discussion.put("resolved", resolved);
                discussion.put("resolvedAt", resolvedAt == null ? null : resolvedAt.toString());
                discussion.put("resolvedBy", resolver);
            }
            discussion.put("notes", Map.of("pageInfo", notePage, "nodes", List.of(note)));
            return discussion;
        }

        private Map<String, @Nullable Object> user(long id, String username) {
            Map<String, @Nullable Object> user = new HashMap<>();
            user.put("id", "gid://gitlab/User/" + id);
            user.put("username", username);
            user.put("name", username);
            return user;
        }

        private PullRequestReviewThread storeThread(PullRequest parent, @Nullable String nodeId) {
            PullRequestReviewThread thread = new PullRequestReviewThread();
            thread.setNativeId(THREAD_NATIVE_ID);
            if (nodeId != null) {
                thread.setNodeId(nodeId);
            }
            thread.setProviderId(Objects.requireNonNull(savedProvider.getId()));
            thread.setPullRequest(parent);
            thread.setState(PullRequestReviewThread.State.UNRESOLVED);
            return threadRepository.save(thread);
        }

        private PullRequest anotherMergeRequest() {
            PullRequest pr = new PullRequest();
            pr.setNativeId(NATIVE_MR_ID + 1);
            pr.setProviderId(Objects.requireNonNull(savedProvider.getId()));
            pr.setNumber(MR_IID + 1);
            pr.setTitle("Another merge request");
            pr.setState(Issue.State.OPEN);
            pr.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/3");
            pr.setMerged(false);
            pr.setAdditions(0);
            pr.setDeletions(0);
            pr.setChangedFiles(0);
            pr.setCommits(0);
            pr.setHeadRefName("feature/other");
            pr.setBaseRefName("main");
            pr.setCreatedAt(Instant.now());
            pr.setUpdatedAt(Instant.now());
            pr.setRepository(savedRepo);
            return pullRequestRepository.save(pr);
        }

        private PullRequestReviewThread thread() {
            return threadRepository
                    .findByNativeIdAndProviderId(THREAD_NATIVE_ID, providerId())
                    .orElseThrow();
        }

        private PullRequestReviewComment comment() {
            return reviewCommentRepository
                    .findByNativeIdAndProviderId(NATIVE_MR_NOTE_ID, providerId())
                    .orElseThrow();
        }

        private @Nullable Long commentThreadId() {
            return transactionTemplate.execute(status -> {
                PullRequestReviewThread thread = comment().getThread();
                return thread == null ? null : thread.getId();
            });
        }

        private @Nullable String resolverLogin() {
            return transactionTemplate.execute(status -> {
                var resolver = thread().getResolvedBy();
                return resolver == null ? null : resolver.getLogin();
            });
        }

        private @Nullable Instant discussionsObservedAt() {
            return pullRequestRepository.findById(savedPr.getId()).orElseThrow().getDiscussionsObservedAt();
        }

        private long providerId() {
            return Objects.requireNonNull(savedProvider.getId());
        }
    }

    private long rowsOf(String table, String parentColumn, Issue parent) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE " + parentColumn + " = ?", Long.class, parent.getId()));
    }

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleMissingRepositoryGracefully() throws Exception {
            repositoryRepository.deleteAll();

            GitLabNoteEventDTO event = loadPayload("note.issue.create");
            assertThatCode(() -> handleOnRoute(event)).doesNotThrowAnyException();
            assertThat(commentRepository.count()).isZero();
        }

        @Test
        @DisplayName("is idempotent — same event twice creates one comment")
        void shouldBeIdempotent() throws Exception {
            handleOnRoute(loadPayload("note.issue.create"));
            long countAfterFirst = commentRepository.count();

            handleOnRoute(loadPayload("note.issue.create"));

            assertThat(commentRepository.count()).isEqualTo(countAfterFirst);
        }

        @Test
        void shouldCreateStubIssueWhenParentMissing() throws Exception {
            // Delete the pre-created issue
            commentRepository.deleteAll();
            issueRepository.deleteAll();

            handleOnRoute(loadPayload("note.issue.create"));

            transactionTemplate.executeWithoutResult(status -> {
                // Should have created a stub issue AND the comment
                assertThat(issueRepository.count()).isEqualTo(1);
                assertThat(commentRepository.count()).isEqualTo(1);

                Issue stubIssue = issueRepository
                        .findByRepositoryIdAndNumber(savedRepo.getId(), ISSUE_IID)
                        .orElse(null);
                assertThat(stubIssue).isNotNull();
                assertThat(stubIssue.getNativeId()).isEqualTo(NATIVE_ISSUE_ID);
            });
        }
    }

    private GitLabNoteEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("gitlab/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitLabNoteEventDTO.class);
    }

    private void setupTestData() {
        savedProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));

        Organization org = new Organization();
        org.setNativeId(1L);
        org.setLogin(FIXTURE_ORG_LOGIN);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("HephaestusTest");
        org.setAvatarUrl("");
        org.setHtmlUrl("https://gitlab.lrz.de/hephaestustest");
        org.setProviderId(Objects.requireNonNull(savedProvider.getId()));
        org = organizationRepository.save(org);

        Repository repo = new Repository();
        repo.setNativeId(246765L);
        repo.setName("demo-repository");
        repo.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        repo.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repo.setVisibility(Repository.Visibility.PRIVATE);
        repo.setDefaultBranch("main");
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setPushedAt(Instant.now());
        repo.setOrganization(org);
        repo.setProviderId(Objects.requireNonNull(savedProvider.getId()));
        savedRepo = repositoryRepository.save(repo);

        // Pre-create Issue (IID 5) — parent for issue notes
        Issue issue = new Issue();
        issue.setNativeId(NATIVE_ISSUE_ID);
        issue.setProviderId(Objects.requireNonNull(savedProvider.getId()));
        issue.setNumber(ISSUE_IID);
        issue.setTitle("Feature: Add user authentication");
        issue.setBody("Implement OAuth2 authentication flow");
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5");
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setRepository(savedRepo);
        savedIssue = issueRepository.save(issue);

        // Pre-create PullRequest (IID 2) — parent for MR notes
        PullRequest pr = new PullRequest();
        pr.setNativeId(NATIVE_MR_ID);
        pr.setProviderId(Objects.requireNonNull(savedProvider.getId()));
        pr.setNumber(MR_IID);
        pr.setTitle("Implement OAuth authentication");
        pr.setBody("This MR implements OAuth2 authentication.\n\nCloses #5");
        pr.setState(Issue.State.OPEN);
        pr.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository/-/merge_requests/2");
        pr.setMerged(false);
        pr.setAdditions(0);
        pr.setDeletions(0);
        pr.setChangedFiles(0);
        pr.setCommits(0);
        pr.setHeadRefName("feature/oauth");
        pr.setBaseRefName("main");
        pr.setBaseRefOid("a".repeat(40));
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.now());
        pr.setRepository(savedRepo);
        savedPr = pullRequestRepository.save(pr);

        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test-gitlab");
        workspace.setDisplayName("HephaestusTest GitLab");
        workspace.resume();
        workspace.setAccountLogin(FIXTURE_ORG_LOGIN);
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        savedWorkspace = workspace;
        workspaceId = workspace.getId();
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(savedProvider.getServerUrl(), 42L, null));
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(42L, AccountType.ORG, FIXTURE_ORG_LOGIN, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionId = connections.saveAndFlush(connection).getId();
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, connectionId);
        monitor.setNameWithOwner(savedRepo.getNameWithOwner());
        monitor.setNativeId(savedRepo.getNativeId());
        monitors.saveAndFlush(monitor);
    }

    /** Remembers the note as the note reconciliation does when GitLab no longer has it. */
    private void deleteOnGitLab(long noteId) {
        transactionTemplate.executeWithoutResult(
                status -> deletedItems.add(savedRepo.getId(), DeletedItemKind.NOTE, List.of(noteId)));
    }

    /** Delivers {@code event} on the connection route of the fixture workspace, as admission would. */
    private <T> @Nullable T onRoute(Object event, Supplier<@Nullable T> handling) {
        return new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        routeSettings,
                        projectAdmission,
                        objectMapper,
                        transactionTemplate,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .call(savedWorkspace, savedRepo, event, handling);
    }

    private void handleOnRoute(GitLabNoteEventDTO event) {
        onRoute(event, () -> {
            TestEventAttempt.handleIn(
                    workspaceId,
                    connectionId,
                    handler,
                    event,
                    new TestEventAttempt(Instant.now(), transactionTemplate, false));
            return null;
        });
    }
}
