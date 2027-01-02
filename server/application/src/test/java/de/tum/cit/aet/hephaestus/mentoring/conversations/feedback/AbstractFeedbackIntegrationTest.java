package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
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
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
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

public abstract class AbstractFeedbackIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @MockitoSpyBean
    protected ProductItemQuery productItems;

    @MockitoSpyBean
    protected Evidence workEvidence;

    protected static final SourceKind CORE = new SourceKind("scm.pull-request.core");

    @MockitoSpyBean
    protected ReadVersions versions;

    @Autowired
    protected FeedbackResponseRepository responses;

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

    protected ReviewCheck check() {
        return check(CheckOutcome.MET);
    }

    protected ReviewCheck negativeCheck() {
        return check(CheckOutcome.NOT_MET);
    }

    private ReviewCheck check(CheckOutcome outcome) {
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
                            + " VALUES (?, ?, ?, 'change', ?, 'AUTOMATIC')",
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
                    """);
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
}
