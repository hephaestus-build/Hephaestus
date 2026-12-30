package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

public abstract class AbstractFeedbackIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ItemIndexService itemIndex;

    protected final long mirrorWork(IdentityProviderType providerKind, boolean pullRequest) {
        var provider = providerKind == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider();
        connectActivitySource(workspace, provider);
        var repository = new Repository();
        repository.setNativeId(5151L);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("restore");
        repository.setNameWithOwner("feedback-org/restore");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setPushedAt(AT);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPrivate(true);
        var stored = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, stored.getNameWithOwner(), 5151L));

        WorkspaceTestFixtures.listReaders(jdbc, List.of(stored.getId()), Duration.ZERO);
        Issue work = pullRequest ? new PullRequest() : new Issue();
        work.setNativeId(8720L);
        work.setProviderId(Objects.requireNonNull(provider.getId()));
        work.setRepository(stored);
        work.setTitle("Work restored from the mirror");
        work.setNumber(23);
        work.setState(Issue.State.OPEN);
        work.setCommentsCount(0);
        work.setCreatedAt(AT);
        var storedWork = issues.saveAndFlush(work);
        var holder = itemIndex.importRoot(
                new ItemRegistration(workspace.getId(), ScmItemEvents.REPOSITORY, stored.getId(), null, null),
                WorkspaceTestFixtures.sourceId(workspace.getId()));
        return itemIndex
                .upsert(new ItemRegistration(
                        workspace.getId(),
                        pullRequest ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.ISSUE,
                        storedWork.getId(),
                        holder.itemId(),
                        null))
                .itemId();
    }

    @MockitoSpyBean
    protected ProductItemQuery productItems;

    @MockitoSpyBean
    protected Evidence workEvidence;

    protected static final SourceKind CORE = new SourceKind("scm.pull-request.core");
    protected static final Map<SourceKind, String> CURRENT_SOURCES = Map.of(CORE, "a".repeat(64));

    @Autowired
    protected FeedbackRepository feedback;

    @Autowired
    protected FeedbackCopyRepository copies;

    @Autowired
    protected FeedbackBasisRepository basis;

    @Autowired
    protected FeedbackSendQueue sendQueue;

    /** The newest send of a feedback, read as its callers read it. */
    protected final Sends sends = new Sends();

    @Autowired
    protected FeedbackResponseRepository responses;

    @Autowired
    protected FeedbackDecisionRepository decisions;

    @Autowired
    protected ResultRepository results;

    @Autowired
    protected ProblemRepository problems;

    @Autowired
    protected JsonMapper mapper;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    @Autowired
    protected PeopleRegistryService people;

    protected Workspace workspace;
    protected long developerId, itemId;
    protected UUID reviewId;
    /** The kind of the reviewed item; a test that reviews another kind sets it before {@link #createReviewOn}. */
    protected String itemKind = "scm.pull_request";

    protected static final Instant AT = Instant.parse("2026-10-14T00:00:00Z");

    /** The provider id of the next work that {@link #laterResult} adds; the fixture's own work has 42. */
    private long nextSourceId = 1000;

    @BeforeEach
    void createFeedbackContext() {
        var owner = persistUser("feedback-owner");
        workspace = createWorkspace("feedback-tests", "Feedback tests", "feedback-org", AccountType.ORG, owner);
        developerId = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        long fixtureItemId = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES"
                        + " (?,'scm.pull_request',42,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT)));
        // NullAway checks the initializer alone, so the field is set here before the helper sets it again.
        reviewId = UUID.randomUUID();
        createReviewOn(fixtureItemId);
        workIs(fixtureItemId, "github:123#31");
    }

    /** The work that Work names for the item; null when the workspace cannot reach it. */
    protected void workIs(long workItemId, @Nullable String target) {
        workIs(workItemId, 11L, target, "https://github.com", "feedback-org/feedback");
    }

    protected void workIs(long workItemId, long connectionId, @Nullable String target, String serverUrl, String path) {
        doReturn(Optional.ofNullable(target)
                        .map(name -> new Evidence.Work(connectionId, name, serverUrl, path, workItemId, null, AT)))
                .when(workEvidence)
                .work(workspace.getId(), workItemId);
    }

    protected void createReviewOn(long reviewedItemId) {
        itemId = reviewedItemId;
        reviewId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                reviewId,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT));
    }

    /** A second claimed developer, a member of the workspace. */
    protected long anotherMember(String name) {
        return anotherMember(name, UUID.randomUUID().toString());
    }

    protected long anotherMember(String name, String subject) {
        var identity =
                new PersonIdentity(Objects.requireNonNull(ensureGitHubProvider().getId()), subject, null);
        people.ensureHuman(identity, name);
        long account = people.claim(identity);
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')",
                workspace.getId(),
                account);
        return account;
    }

    protected Feedback piece(FeedbackDestination destination, FeedbackState state, @Nullable Instant deliveredAt) {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemKind(itemKind)
                .itemId(itemId)
                .developerId(developerId)
                .destination(destination)
                .state(state)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .deliveredAt(deliveredAt)
                .build());
    }

    protected FeedbackCopy summary(Feedback parent, FeedbackCopyState state) {
        return summary(parent, state, null);
    }

    protected FeedbackCopy summary(Feedback parent, FeedbackCopyState state, @Nullable FeedbackStopReason reason) {
        return summary(parent, state, reason, "copy-" + FeedbackIds.copy(parent.getId(), FeedbackCopyKind.SUMMARY, 0));
    }

    /** A summary whose shown states carry {@code externalRef} as their provider receipt. */
    protected FeedbackCopy summary(
            Feedback parent, FeedbackCopyState state, @Nullable FeedbackStopReason reason, String externalRef) {
        UUID id = FeedbackIds.copy(parent.getId(), FeedbackCopyKind.SUMMARY, 0);
        boolean fenced = state == FeedbackCopyState.WRITE_STARTED
                || state == FeedbackCopyState.POSTED
                || state == FeedbackCopyState.RETRACTED;
        boolean shown = state == FeedbackCopyState.POSTED || state == FeedbackCopyState.RETRACTED;
        return copies.saveAndFlush(FeedbackCopy.builder()
                .id(id)
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .kind(FeedbackCopyKind.SUMMARY)
                .position(0)
                .state(state)
                .stopReason(reason)
                .writeKey(id.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(id))
                .writeStartedAt(fenced ? AT : null)
                .externalRef(shown ? externalRef : null)
                .postedAt(shown ? AT : null)
                .createdAt(AT)
                .build());
    }

    protected Result result() {
        return result(ResultOutcome.MET, null, null);
    }

    protected Result negativeResult() {
        return result(ResultOutcome.NOT_MET, null, null);
    }

    protected Result resultWithStateFilter(String dimension, String value) {
        return result(ResultOutcome.MET, dimension, value);
    }

    private Result result(ResultOutcome outcome, @Nullable String dimension, @Nullable String value) {
        doReturn(new ProductItemQuery.FingerprintRead(CURRENT_SOURCES, null))
                .when(productItems)
                .read(
                        eq(new ItemRef(workspace.getId(), itemId, new ItemKind(itemKind), 42L, null, null)),
                        any(),
                        any(),
                        any());
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_model_digest(?::jsonb)", String.class, mapper.writeValueAsString(slots)));
        String method = mapper.writeValueAsString(new ReviewMethod(1, digest, slots));
        Long practiceId = jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence('practice','id'))", Long.class);
        Long versionId =
                jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence('practice_version','id'))", Long.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO"
                            + " practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)"
                            + " VALUES (?, ?, ?, 'scm.pull_request', ?, 'AUTOMATIC')",
                    practiceId,
                    workspace.getId(),
                    "test-" + practiceId,
                    versionId);
            jdbc.update(
                    "INSERT INTO"
                            + " practice_version(id,workspace_id,practice_id,number,definition)"
                            + " VALUES (?,?,?,1,?::jsonb)",
                    versionId,
                    workspace.getId(),
                    practiceId,
                    """
                    {"name":"Regression tests","criteria":"Cover failures.","about":"AUTHOR",
                     "reviewOn":{"events":["scm.pull_request.updated"],"state":{}},"appliesWhen":null,
                     "reads":{"sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
                     "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},
                     "script":null,"scan":null,"lineNotes":false,
                     "guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}
                    """.replace(
                                    "\"state\":{}",
                                    dimension == null || value == null
                                            ? "\"state\":{}"
                                            : "\"state\":{" + mapper.writeValueAsString(dimension) + ":["
                                                    + mapper.writeValueAsString(value) + "]}"));
            jdbc.update(
                    "INSERT INTO"
                            + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method,capture_decision,level)"
                            + " VALUES (?,?,?,?,'READY',?::jsonb,?::jsonb,'ITEM')",
                    reviewId,
                    practiceId,
                    workspace.getId(),
                    versionId,
                    method,
                    mapper.writeValueAsString(Map.of("sourceFingerprints", Map.of(CORE.value(), "a".repeat(64)))));
            jdbc.update(
                    "INSERT INTO"
                            + " review_item(review_id,practice_id,item_id,item_kind,item_path,workspace_id,item_version,state)"
                            + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),?,'v1','LISTED')",
                    reviewId,
                    practiceId,
                    itemId,
                    itemId,
                    workspace.getId(),
                    itemId,
                    workspace.getId(),
                    workspace.getId());
        });
        return resultRow(Objects.requireNonNull(practiceId), versionId, outcome, AT);
    }

    /**
     * A result on the practice of {@code sibling}, about new work, from a new review that the work occasioned. The
     * review then becomes {@link #reviewId}, and its work {@link #itemId}.
     */
    protected Result laterResult(Result sibling, ResultOutcome outcome, Instant recordedAt) {
        long work = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES"
                        + " (?,'scm.pull_request',?,?) RETURNING id",
                Long.class,
                workspace.getId(),
                nextSourceId++,
                Timestamp.from(AT)));
        UUID siblingReview = sibling.getReviewId();
        createReviewOn(work);
        jdbc.update("UPDATE review SET origin='EVENT' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO"
                            + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method,capture_decision,level)"
                            + " SELECT ?,practice_id,workspace_id,practice_version_id,status,method,capture_decision,level"
                            + " FROM review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?",
                    reviewId,
                    workspace.getId(),
                    siblingReview,
                    sibling.getPracticeId());
            jdbc.update(
                    "INSERT INTO"
                            + " review_item(review_id,practice_id,item_id,item_kind,item_path,workspace_id,item_version,state)"
                            + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),?,'v1','LISTED')",
                    reviewId,
                    sibling.getPracticeId(),
                    itemId,
                    itemId,
                    workspace.getId(),
                    itemId,
                    workspace.getId(),
                    workspace.getId());
        });
        return resultRow(sibling.getPracticeId(), sibling.getPracticeVersionId(), outcome, recordedAt);
    }

    private Result resultRow(long practiceId, @Nullable Long versionId, ResultOutcome outcome, Instant recordedAt) {
        var evidence = AdmittedResultFixtures.evidence("scm.pull-request.core");
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            var row = results.saveAndFlush(Result.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(workspace.getId())
                    .reviewId(reviewId)
                    .practiceId(practiceId)
                    .practiceVersionId(versionId)
                    .itemId(itemId)
                    .itemKind(itemKind)
                    .itemVersion("v1")
                    .developerId(developerId)
                    .outcome(outcome)
                    .severity(outcome == ResultOutcome.NOT_MET ? Severity.MAJOR : null)
                    .summary(
                            outcome == ResultOutcome.NOT_MET
                                    ? "Cover the failure" + " case."
                                    : "The tests cover the" + " failure" + " case.")
                    .explanation("The recorded test coverage" + " supports this result.")
                    .facts(JsonNodeFactory.instance
                            .objectNode()
                            .put("source", "host")
                            .put("complete", true)
                            .put("reads", 1)
                            .put("truncatedReads", 0)
                            .put("failedReads", 0)
                            .set("receipts", JsonNodeFactory.instance.arrayNode()))
                    .evidence(evidence)
                    .evidenceVersion((short) 1)
                    .recordedAt(recordedAt)
                    .build());
            if (outcome == ResultOutcome.NOT_MET) {
                problems.saveAndFlush(Problem.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(workspace.getId())
                        .resultId(row.getId())
                        .position(0)
                        .severity(Severity.MAJOR)
                        .summary("Cover the failure case.")
                        .explanation("The captured event requires" + " regression coverage.")
                        .citations(evidence.path("citations"))
                        .basis(JsonNodeFactory.instance
                                .objectNode()
                                .put("type", "duty")
                                .put("criterionQuote", "Cover failures.")
                                .put("event", 0)
                                .put("explanation", "The captured event" + " requires" + " regression" + " coverage."))
                        .build());
            }
            return row;
        }));
    }

    protected void bind(Feedback parent, Result result) {
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(parent.getId(), result.getId(), null))
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .resultId(result.getId())
                .developerId(developerId)
                .ordinal(0)
                .build());
    }

    protected void markIncorrect(UUID resultId) {
        jdbc.update(
                "INSERT INTO result_mark(id,workspace_id,result_id,kind,reason,created_by_id,created_at)"
                        + " VALUES (?,?,?,'INCORRECT','Review the basis.',?,now())",
                UUID.randomUUID(),
                workspace.getId(),
                resultId,
                developerId);
    }

    /** Records the results that composition based each copy of the row on, keyed {@code KIND:position}. */
    protected void trace(Feedback row, Map<String, UUID> basedOn) {
        var traced = basedOn.entrySet().stream()
                .map(entry -> Map.of(
                        "kind",
                        entry.getKey().substring(0, entry.getKey().indexOf(':')),
                        "position",
                        Integer.parseInt(entry.getKey().substring(entry.getKey().indexOf(':') + 1)),
                        "basedOn",
                        List.of(Map.of("resultId", entry.getValue().toString()))))
                .toList();
        jdbc.update(
                "UPDATE review SET checks = COALESCE(checks, '{}'::jsonb)"
                        + " || jsonb_build_object('feedbackComposition', jsonb_build_object(?::text, ?::jsonb))"
                        + " WHERE id=?",
                row.getId().toString(),
                mapper.writeValueAsString(Map.of("copies", traced)),
                row.getReviewId());
    }

    protected final class Sends {
        public Optional<FeedbackSend> findById(UUID feedbackId) {
            return sendQueue.current(workspace.getId(), feedbackId);
        }

        public Optional<FeedbackSend> findByFeedbackIdAndWorkspaceId(UUID feedbackId, long workspaceId) {
            return sendQueue.current(workspaceId, feedbackId);
        }
    }
}
