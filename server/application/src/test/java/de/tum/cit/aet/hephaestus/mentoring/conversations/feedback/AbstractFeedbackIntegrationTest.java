package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.admission.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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

public abstract class AbstractFeedbackIntegrationTest extends AbstractWorkspaceIntegrationTest {

    protected final long mirrorWork(IdentityProviderType providerKind, boolean pullRequest) {
        var provider = providerKind == IdentityProviderType.GITHUB ? ensureGitHubProvider() : ensureGitLabProvider();
        connectActivitySource(workspace, provider);
        long connectionId = WorkspaceTestFixtures.sourceId(workspace.getId());
        var place = StoredWorkFixtures.place(jdbc, provider, "feedback-org/restore", 5151L, "PRIVATE");
        StoredWorkFixtures.connect(jdbc, workspace.getId(), connectionId, place);
        WorkspaceTestFixtures.listReaders(jdbc, List.of(place.id()), Duration.ZERO);
        var work = StoredWorkFixtures.work(jdbc, place, pullRequest, 23, "Work restored from the mirror", null);
        fixtureRows.update(
                "UPDATE " + work.table() + " SET created_at = ? WHERE id = ?", AT.atOffset(ZoneOffset.UTC), work.id());
        return work.select(workspace.getId(), connectionId).itemId();
    }

    @MockitoSpyBean
    protected ProductItemQuery productItems;

    @MockitoSpyBean
    protected Evidence workEvidence;

    protected static final SourceKind CORE = new SourceKind("scm.pull-request.core");

    @MockitoSpyBean
    protected ReadVersions versions;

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
    protected CheckRepository checks;

    @Autowired
    protected FindingRepository findings;

    @Autowired
    protected StoredChecks stored;

    @Autowired
    protected JsonMapper mapper;

    @Autowired
    @FixtureSql.Rows
    protected JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    protected JdbcTemplate fixtureRows;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    @Autowired
    protected PeopleRegistryService people;

    protected Workspace workspace;
    protected long developerId, itemId;
    protected UUID reviewId;
    /** The kind of the reviewed item; a test that reviews another kind sets it before {@link #createReviewOn}. */
    protected String itemKind = "github.pull_request";

    protected static final Instant AT = Instant.parse("2026-10-14T00:00:00Z");

    /** The provider id of the next work that {@link #laterCheck} adds; the fixture's own work has 42. */
    private long nextSourceId = 1000;

    @BeforeEach
    void createFeedbackContext() {
        var owner = persistUser("feedback-owner");
        workspace = createWorkspace("feedback-tests", "Feedback tests", "feedback-org", AccountType.ORG, owner);
        developerId = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long fixtureItemId = WorkFixtures.supply(
                        workspace.getId(),
                        WorkFixtures.active(workspace.getId(), selectedKind),
                        selectedKind,
                        "42",
                        null)
                .itemId();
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
        fixtureRows.update(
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
        fixtureRows.update(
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

    protected ReviewCheck check() {
        return check(CheckOutcome.MET, null, null);
    }

    protected ReviewCheck negativeCheck() {
        return check(CheckOutcome.NOT_MET, null, null);
    }

    protected ReviewCheck checkWithStateFilter(String dimension, String value) {
        return check(CheckOutcome.MET, dimension, value);
    }

    private ReviewCheck check(CheckOutcome outcome, @Nullable String dimension, @Nullable String value) {
        doReturn(ReadVersions.State.SAME).when(versions).compare(any(), any(), anyLong(), any());
        doReturn(Currentness.CURRENT)
                .when(productItems)
                .compareRevision(argThat(item -> item != null && item.itemId() == itemId), any());
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        String digest = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT review_model_digest(?::jsonb)", String.class, mapper.writeValueAsString(slots)));
        String method = mapper.writeValueAsString(new ReviewMethod(1, digest, slots));
        Long practiceId =
                fixtureRows.queryForObject("SELECT nextval(pg_get_serial_sequence('practice','id'))", Long.class);
        Long versionId = fixtureRows.queryForObject(
                "SELECT nextval(pg_get_serial_sequence('practice_version','id'))", Long.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            fixtureRows.update(
                    "INSERT INTO"
                            + " practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)"
                            + " VALUES (?, ?, ?, 'pull_request', ?, 'AUTOMATIC')",
                    practiceId,
                    workspace.getId(),
                    "test-" + practiceId,
                    versionId);
            fixtureRows.update(
                    "INSERT INTO"
                            + " practice_version(id,workspace_id,practice_id,number,definition)"
                            + " VALUES (?,?,?,1,?::jsonb)",
                    versionId,
                    workspace.getId(),
                    practiceId,
                    """
                    {"name":"Regression tests","criteria":"Cover failures.","about":"AUTHOR",
                     "reviewOn":{"events":["new_version"],"state":{}},"appliesWhen":null,
                     "reads":{"sources":[{"source":"scm.pull-request.core","need":"COMPLETE"}]},
                     "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},
                     "script":null,"commentAtPlace":false,
                     "guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}
                    """.replace(
                                    "\"state\":{}",
                                    dimension == null || value == null
                                            ? "\"state\":{}"
                                            : "\"state\":{" + mapper.writeValueAsString(dimension) + ":["
                                                    + mapper.writeValueAsString(value) + "]}"));
            fixtureRows.update(
                    "INSERT INTO"
                            + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method)"
                            + " VALUES (?,?,?,?,'READY',?::jsonb)",
                    reviewId,
                    practiceId,
                    workspace.getId(),
                    versionId,
                    method);
            fixtureRows.update(
                    "INSERT INTO"
                            + " review_item(review_id,practice_id,item_id,item_kind,workspace_id,item_version,state)"
                            + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'v1','LISTED')",
                    reviewId,
                    practiceId,
                    itemId,
                    itemId,
                    workspace.getId(),
                    workspace.getId());
        });
        return checkRow(Objects.requireNonNull(practiceId), versionId, outcome, recordedAt());
    }

    /** When a check is recorded. The time that a copy on the work has starts here. */
    protected Instant recordedAt() {
        return AT;
    }

    /**
     * A check on the practice of {@code sibling}, about new work, from a new review that the work occasioned. The
     * review then becomes {@link #reviewId}, and its work {@link #itemId}.
     */
    protected ReviewCheck laterCheck(ReviewCheck sibling, CheckOutcome outcome, Instant recordedAt) {
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long work = WorkFixtures.supply(
                        workspace.getId(),
                        WorkFixtures.active(workspace.getId(), selectedKind),
                        selectedKind,
                        Long.toString(nextSourceId++),
                        null)
                .itemId();
        UUID siblingReview = sibling.getReviewId();
        createReviewOn(work);
        fixtureRows.update(
                "UPDATE review SET origin='EVENT' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            fixtureRows.update(
                    "INSERT INTO"
                            + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method)"
                            + " SELECT ?,practice_id,workspace_id,practice_version_id,status,method"
                            + " FROM review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?",
                    reviewId,
                    workspace.getId(),
                    siblingReview,
                    sibling.getPracticeId());
            fixtureRows.update(
                    "INSERT INTO"
                            + " review_item(review_id,practice_id,item_id,item_kind,workspace_id,item_version,state)"
                            + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'v1','LISTED')",
                    reviewId,
                    sibling.getPracticeId(),
                    itemId,
                    itemId,
                    workspace.getId(),
                    workspace.getId());
        });
        return checkRow(sibling.getPracticeId(), sibling.getPracticeVersionId(), outcome, recordedAt);
    }

    private ReviewCheck checkRow(long practiceId, @Nullable Long versionId, CheckOutcome outcome, Instant recordedAt) {
        var quote = AdmittedResultFixtures.citation("scm.pull-request.core");
        boolean negative = outcome == CheckOutcome.NOT_MET;
        var problem = new ProblemCandidate(
                0,
                null,
                Severity.MAJOR,
                "Cover the failure case.",
                "The captured event requires regression coverage.",
                List.of(quote),
                new DutyBasis("Cover failures.", 0, "The captured event requires regression coverage."),
                null);
        return stored.store(
                workspace.getId(),
                reviewId,
                itemKind,
                new CheckCandidate(
                        practiceId,
                        Objects.requireNonNull(versionId),
                        itemId,
                        "v1",
                        About.account(developerId, AboutRole.AUTHOR.name()),
                        outcome,
                        negative ? "Cover the failure case." : "The tests cover the failure case.",
                        "The recorded test coverage supports this check.",
                        new CheckEvidence(List.of(quote), null, null, List.of()),
                        null,
                        WorkflowFacts.empty(),
                        negative ? List.of(problem) : List.of()),
                null,
                recordedAt);
    }

    protected void bind(Feedback parent, ReviewCheck check) {
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(parent.getId(), check.getId(), null))
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .checkId(check.getId())
                .developerId(developerId)
                .ordinal(0)
                .build());
    }

    protected void markIncorrect(UUID checkId) {
        fixtureRows.update(
                "INSERT INTO check_mark(id,workspace_id,check_id,kind,reason,created_by_id,created_at)"
                        + " VALUES (?,?,?,'INCORRECT','Review the basis.',?,now())",
                UUID.randomUUID(),
                workspace.getId(),
                checkId,
                developerId);
    }

    /** Records the checks that composition based each copy of the row on, keyed {@code KIND:position}. */
    protected void trace(Feedback row, Map<String, UUID> basedOn) {
        var traced = basedOn.entrySet().stream()
                .map(entry -> Map.of(
                        "kind",
                        entry.getKey().substring(0, entry.getKey().indexOf(':')),
                        "position",
                        Integer.parseInt(entry.getKey().substring(entry.getKey().indexOf(':') + 1)),
                        "basedOn",
                        List.of(Map.of("checkId", entry.getValue().toString()))))
                .toList();
        fixtureRows.update(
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
