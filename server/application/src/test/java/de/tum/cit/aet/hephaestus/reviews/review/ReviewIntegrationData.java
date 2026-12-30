package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@TestComponent
@RequiredArgsConstructor
public class ReviewIntegrationData {
    private final WorkspaceRepository workspaces;
    private final AccountRepository accounts;
    private final MembershipRepository memberships;
    private final ItemRepository items;
    private final PracticeVersionService versions;
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository reviewItems;
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final ResultMarkRepository marks;
    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper json;
    private final ProductItemQuery productItems;
    private final ClasspathSourceCatalogRegistry sourceCatalog;

    public record Scenario(Workspace workspace, Account account, Practice practice, Item item) {}

    /** A personal request receipt before any observations exist. */
    @Transactional
    public Review requestedReview(Scenario target, ReviewStatus status, long requester) {
        var at = Instant.now();
        return reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(target.workspace().getId())
                .itemId(target.item().getId())
                .itemKind(target.item().getKind().value())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(ReviewAudience.PERSONAL)
                .requestedById(requester)
                .status(status)
                .orderedAt(at)
                .createdAt(at)
                .admittedAt(status == ReviewStatus.QUEUED ? null : at)
                .completedAt(status.isTerminal() ? at : null)
                .stopReason(
                        switch (status) {
                            case PARTIAL -> ReviewStopReason.RESULT_WITHHELD;
                            case FAILED -> ReviewStopReason.EXECUTION_FAILED;
                            case CANCELLED -> ReviewStopReason.CANCELLED_BY_ADMIN;
                            default -> null;
                        })
                .build());
    }

    @Transactional
    public Scenario scenario() {
        return scenario(DefinitionTestFixtures.definition());
    }

    @Transactional
    public Scenario scenario(PracticeDefinition definition) {
        return scenario(new ItemKind("scm.pull_request"), definition);
    }

    @Transactional
    public Scenario scenario(ItemKind kind, PracticeDefinition definition) {
        return scenario(
                kind,
                definition,
                ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE),
                "s5-practice-" + UUID.randomUUID().toString().substring(0, 8));
    }

    /** A new workspace with a practice of the same slug on the same provider work: only the workspace differs. */
    @Transactional
    public Scenario inAnotherWorkspace(Scenario s) {
        return scenario(
                s.item().getKind(),
                DefinitionTestFixtures.definition(),
                Objects.requireNonNull(s.item().getSourceId()),
                s.practice().getSlug());
    }

    private Scenario scenario(ItemKind kind, PracticeDefinition definition, long sourceId, String practiceSlug) {
        var workspace = WorkspaceTestFixtures.activeWorkspace("s5-" + UUID.randomUUID());
        workspace.getFeatures().setPracticesEnabled(true);
        WorkspaceTestFixtures.saveWithSettings(workspaces, jdbcTemplate, workspace);
        var account = accounts.saveAndFlush(new Account("S5 developer"));
        var membership = new Membership();
        membership.setId(new Membership.Id(workspace.getId(), account.getId()));
        membership.setWorkspace(workspace);
        membership.setRole(Membership.WorkspaceRole.OWNER);
        memberships.saveAndFlush(membership);
        var item = new Item();
        item.setWorkspaceId(workspace.getId());
        item.setKind(kind);
        item.setSourceId(sourceId);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), practiceSlug, item.getKind(), definition, null, 0, account.getId()));
        return new Scenario(workspace, account, practice, item);
    }

    /** The same developer and practice in the same workspace, on another piece of work. */
    @Transactional
    public Scenario onOtherWork(Scenario s) {
        return onOtherWork(s, s.item().getKind(), ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE));
    }

    /** The same developer and practice in the same workspace, on the work {@code sourceId} of {@code kind}. */
    @Transactional
    public Scenario onOtherWork(Scenario s, ItemKind kind, long sourceId) {
        return onOtherWork(s, kind, sourceId, null);
    }

    @Transactional
    public Scenario onOtherWork(Scenario s, ItemKind kind, long sourceId, @Nullable Long connectionId) {
        var item = new Item();
        item.setConnectionId(connectionId);
        if (connectionId != null) {
            item.setSourceTool(jdbc.sql("SELECT kind FROM connection WHERE workspace_id=:ws AND id=:id")
                    .param("ws", s.workspace().getId())
                    .param("id", connectionId)
                    .query(String.class)
                    .single());
        }
        item.setWorkspaceId(s.workspace().getId());
        item.setKind(kind);
        item.setSourceId(sourceId);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        return new Scenario(s.workspace(), s.account(), s.practice(), item);
    }

    @Transactional
    public Account member(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        var account = accounts.saveAndFlush(new Account("Another developer"));
        var membership = new Membership();
        membership.setId(new Membership.Id(workspaceId, account.getId()));
        membership.setWorkspace(workspace);
        membership.setRole(Membership.WorkspaceRole.MEMBER);
        memberships.saveAndFlush(membership);
        return account;
    }

    public JsonNode capturedSources(Scenario scenario) {
        var kinds = sourceCatalog.current().sources().stream()
                .filter(contract -> contract.appliesTo(scenario.item().getKind().value()))
                .map(SourceContract::kind)
                .collect(Collectors.toSet());
        return capturedSources(scenario, kinds);
    }

    private JsonNode capturedSources(Scenario scenario, Set<SourceKind> kinds) {
        var item = productItems.require(
                scenario.workspace().getId(), scenario.item().getId());
        var sources = productItems.read(item, kinds, null, null).fingerprints();
        var facts = json.createObjectNode();
        var fingerprints = facts.putObject("sourceFingerprints");
        sources.forEach((kind, fingerprint) -> fingerprints.put(kind.value(), fingerprint));
        return facts;
    }

    /** {@code result} as its review admits it for {@code developer}, without citations and problems. */
    public static AdmittedResultSnapshot admitted(Result result, @Nullable Long developer) {
        var candidate = new ResultCandidate(
                result.getPracticeId(),
                Objects.requireNonNull(result.getPracticeVersionId()),
                result.getItemId(),
                Objects.requireNonNull(result.getItemVersion()),
                developer,
                result.getOutcome(),
                "Recorded result",
                "The captured work supports this result.",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of());
        return new AdmittedResultSnapshot(result.getId(), candidate, List.of());
    }

    @Transactional
    public Result result(Scenario s, ResultOutcome outcome, Instant at) {
        return result(s, outcome, at, at);
    }

    /** A staff-visible control that can still name a person, as an operational review can. */
    @Transactional
    public Result operationalResult(Scenario s, ResultOutcome outcome, Instant at) {
        return operationalResult(s, outcome, at, at);
    }

    @Transactional
    public Result operationalResult(Scenario s, ResultOutcome outcome, Instant orderedAt, Instant recordedAt) {
        return operationalResult(s, outcome, orderedAt, recordedAt, null);
    }

    @Transactional
    public Result operationalResult(
            Scenario s, ResultOutcome outcome, Instant orderedAt, Instant recordedAt, @Nullable UUID copyId) {
        return result(
                s,
                outcome,
                orderedAt,
                recordedAt,
                "version-" + UUID.randomUUID(),
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                null,
                true,
                ReviewAudience.OPERATIONAL,
                copyId,
                null);
    }

    @Transactional
    public Result result(Scenario s, ResultOutcome outcome, Instant orderedAt, Instant recordedAt) {
        return result(s, outcome, orderedAt, recordedAt, "version-" + UUID.randomUUID());
    }

    @Transactional
    public Result result(Scenario s, ResultOutcome outcome, Instant orderedAt, Instant recordedAt, String itemVersion) {
        return result(s, outcome, orderedAt, recordedAt, itemVersion, WorkflowFacts.empty());
    }

    @Transactional
    public Result result(Scenario s, ResultOutcome outcome, Instant at, ReviewStatus status) {
        return result(s, outcome, at, status, stopReason(status));
    }

    @Transactional
    public Result result(
            Scenario s, ResultOutcome outcome, Instant at, ReviewStatus status, @Nullable ReviewStopReason reason) {
        return result(s, outcome, at, at, "version-" + UUID.randomUUID(), WorkflowFacts.empty(), status, reason);
    }

    @Transactional
    public Result result(
            Scenario s,
            ResultOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            WorkflowFacts coverage) {
        return result(s, outcome, orderedAt, recordedAt, itemVersion, coverage, ReviewStatus.COMPLETE, null);
    }

    /** A review whose capture carries just the fingerprints its own practice asked for. */
    @Transactional
    public Result resultWithDeclaredSources(Scenario s, ResultOutcome outcome, Instant at) {
        var definition = json.treeToValue(s.practice().getCurrentVersion().getDefinition(), PracticeDefinition.class);
        var kinds = definition.reads().sources().stream()
                .map(source -> source.source())
                .collect(Collectors.toSet());
        return result(
                s,
                outcome,
                at,
                at,
                "version-" + UUID.randomUUID(),
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                kinds,
                true,
                ReviewAudience.PERSONAL,
                null,
                null);
    }

    private Result result(
            Scenario s,
            ResultOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            WorkflowFacts coverage,
            ReviewStatus status,
            @Nullable ReviewStopReason reason) {
        return result(
                s,
                outcome,
                orderedAt,
                recordedAt,
                itemVersion,
                coverage,
                status,
                reason,
                null,
                true,
                ReviewAudience.PERSONAL,
                null,
                null);
    }

    /** A completed personal review with its capture receipt retained on the judged item. */
    @Transactional
    public Result resultWithCustody(
            Scenario s,
            ResultOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            HistoryCustody custody) {
        return result(
                s,
                outcome,
                orderedAt,
                recordedAt,
                itemVersion,
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                null,
                true,
                ReviewAudience.PERSONAL,
                null,
                custody);
    }

    /** A completed operational review with its capture receipt retained on the judged item. */
    @Transactional
    public Result operationalResultWithCustody(
            Scenario s,
            ResultOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            HistoryCustody custody) {
        return result(
                s,
                outcome,
                orderedAt,
                recordedAt,
                itemVersion,
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                null,
                true,
                ReviewAudience.OPERATIONAL,
                null,
                custody);
    }

    /** A result that names no person, such as a scan's result for a file. */
    @Transactional
    public Result resultWithoutPerson(Scenario s, ResultOutcome outcome, Instant at) {
        return result(
                s,
                outcome,
                at,
                at,
                "version-" + UUID.randomUUID(),
                WorkflowFacts.empty(),
                ReviewStatus.COMPLETE,
                null,
                null,
                false,
                ReviewAudience.PERSONAL,
                null,
                null);
    }

    private Result result(
            Scenario s,
            ResultOutcome outcome,
            Instant orderedAt,
            Instant recordedAt,
            String itemVersion,
            WorkflowFacts coverage,
            ReviewStatus status,
            @Nullable ReviewStopReason reason,
            @Nullable Set<SourceKind> declaredSources,
            boolean withPerson,
            ReviewAudience audience,
            @Nullable UUID copyId,
            @Nullable HistoryCustody custody) {
        @Nullable Long person = withPerson ? s.account().getId() : null;
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(s.workspace().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(audience)
                .requestedById(s.account().getId())
                .status(status)
                .itemVersion(itemVersion)
                .orderedAt(orderedAt)
                .createdAt(orderedAt)
                .admittedAt(recordedAt)
                .completedAt(status.isTerminal() ? recordedAt : null)
                .stopReason(reason)
                .build();
        reviews.saveAndFlush(review);
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .practiceVersionId(s.practice().getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.DONE)
                .itemsListed(1)
                .listingComplete(true)
                .captureDecision(declaredSources == null ? capturedSources(s) : capturedSources(s, declaredSources))
                .method(method())
                .build());
        var baseEvidence = json.convertValue(json.readTree("""
            {"citations":[{"sourceKind":"scm.pull-request.diff","sourcePath":"inputs/sources/scm/diff.patch","path":"src/Main.java","side":"NEW","commit":"commit-1","startLine":1,"endLine":1,"quote":"changed();","verification":{"status":"VERIFIED","itemSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","quoteSha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}}],"openQuestions":[]}
            """), ResultEvidence.class);
        var evidence = json.valueToTree(new ResultEvidence(
                baseEvidence.citations(),
                null,
                outcome == ResultOutcome.DOES_NOT_APPLY
                        ? new InapplicabilityWarrant(
                                List.of(baseEvidence.citations().getFirst().sourceKind()),
                                "This practice requires a matching change.",
                                "The captured work has no matching change.",
                                null)
                        : null,
                outcome == ResultOutcome.COULD_NOT_DETERMINE
                        ? List.of(new OpenQuestion(
                                "Does the changed branch cover this case?",
                                "A focused execution would settle it.",
                                null))
                        : List.of()));
        var member = reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemPath(s.item().getPath())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.LISTED)
                .detail(custody == null ? null : json.createObjectNode().set("custody", json.valueToTree(custody)))
                .build());
        freeze(review, person, s.practice());
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .practiceVersionId(s.practice().getCurrentVersion().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemPath(s.item().getPath())
                .itemVersion(review.getItemVersion())
                .developerId(person)
                .outcome(outcome)
                .summary("Recorded result")
                .explanation("The captured change supports this result.")
                .severity(outcome == ResultOutcome.NOT_MET ? Severity.MAJOR : null)
                .evidence(evidence)
                .evidenceCopyId(copyId)
                .facts(json.valueToTree(coverage))
                .recordedAt(recordedAt)
                .build();
        results.saveAndFlush(result);
        if (outcome == ResultOutcome.NOT_MET)
            problems.save(Problem.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(s.workspace().getId())
                    .resultId(result.getId())
                    .position(0)
                    .key("problem-1")
                    .severity(Severity.MAJOR)
                    .summary("A recorded problem")
                    .explanation("The captured change introduces the problem.")
                    .citations(evidence.get("citations"))
                    .basis(json.valueToTree(new IntroducedBasis(0, "The change introduces this problem.")))
                    .nextStep("Adjust the changed branch.")
                    .build());
        member.judge();
        member.setAttemptedAt(recordedAt);
        reviewItems.saveAndFlush(member);
        return result;
    }

    /**
     * A review of the scenario's work that is queued or running and has recorded no result: selection froze
     * {@code subject} on its listed item, and {@code requester} ordered it, or nobody when activity started it.
     */
    @Transactional
    public Review activeReview(
            Scenario s, long subject, ReviewStatus status, Instant orderedAt, @Nullable Long requester) {
        return activeReview(s, subject, status, orderedAt, requester, ReviewKind.ITEM, ReviewVersionKind.ITEM_REVISION);
    }

    @Transactional
    public Review activeReview(
            Scenario s,
            long subject,
            ReviewStatus status,
            Instant orderedAt,
            @Nullable Long requester,
            ReviewKind kind,
            ReviewVersionKind versionKind) {
        var origin = requester == null ? ReviewOrigin.EVENT : ReviewOrigin.REQUEST;
        if (kind == ReviewKind.TRIAL) origin = ReviewOrigin.TRIAL;
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(s.workspace().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .kind(kind)
                .origin(origin)
                .versionKind(versionKind)
                .audience(ReviewAudience.PERSONAL)
                .requestedById(requester)
                .status(status)
                .itemVersion("version-" + UUID.randomUUID())
                .orderedAt(orderedAt)
                .createdAt(orderedAt)
                .build());
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .practiceVersionId(s.practice().getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.QUEUED)
                .itemsListed(1)
                .listingComplete(true)
                .captureDecision(json.createObjectNode())
                .method(method())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemPath(s.item().getPath())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.LISTED)
                .build());
        freeze(review, subject, s.practice());
        return review;
    }

    /**
     * A started review of {@code practices} practices, queued again while its job waits for its next attempt, after
     * earlier attempts ended the first {@code ended} of them.
     */
    @Transactional
    public Review continuingReview(Scenario s, long subject, int ended, int practices) {
        return continuingReview(s, subject, ended, practices, AboutRole.AUTHOR);
    }

    @Transactional
    public Review continuingReview(Scenario s, long subject, int ended, int practices, AboutRole additionalRole) {
        var review = activeReview(s, subject, ReviewStatus.QUEUED, Instant.now().minusSeconds(600), null);
        jdbc.sql("UPDATE review SET checks=checks||jsonb_build_object('startedAt',now()) WHERE id=:id")
                .param("id", review.getId())
                .update();
        for (int i = 1; i < practices; i++) {
            var practice = versions.create(new PracticeVersionService.NewPractice(
                    s.workspace().getId(),
                    "s5-practice-" + UUID.randomUUID().toString().substring(0, 8),
                    s.practice().getKind(),
                    DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), additionalRole),
                    null,
                    0,
                    s.account().getId()));
            assignments.saveAndFlush(ReviewPractice.builder()
                    .workspaceId(s.workspace().getId())
                    .reviewId(review.getId())
                    .practiceId(practice.getId())
                    .practiceVersionId(practice.getCurrentVersion().getId())
                    .level(PracticeLevel.ITEM)
                    .status(ReviewPracticeStatus.QUEUED)
                    .itemsListed(1)
                    .listingComplete(true)
                    .captureDecision(json.createObjectNode())
                    .method(method())
                    .build());
            reviewItems.saveAndFlush(ReviewItem.builder()
                    .workspaceId(s.workspace().getId())
                    .reviewId(review.getId())
                    .practiceId(practice.getId())
                    .itemId(s.item().getId())
                    .itemKind(s.item().getKind().value())
                    .itemPath(s.item().getPath())
                    .itemVersion(review.getItemVersion())
                    .state(ReviewItemState.LISTED)
                    .build());
        }
        var job = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,config_snapshot,submitted_at)
            VALUES(:id,:review,:ws,'QUEUED',:run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run),'NONE',:trace,CAST(:input AS jsonb),'{}'::jsonb,now())
            """)
                .param("id", job)
                .param("run", RuntimeJobTestData.insertRun(jdbc, s.workspace().getId(), review.getId(), "QUEUED", 3))
                .param("review", review.getId())
                .param("ws", s.workspace().getId())
                .param("trace", job.toString().replace("-", ""))
                .param(
                        "input",
                        json.writeValueAsString(Map.of("itemId", s.item().getId(), "assignments", List.of())))
                .update();
        // The first attempt bound every practice to the job; the attempts since ended the first `ended` of them.
        jdbc.sql("UPDATE review_item SET job_id=:job WHERE workspace_id=:ws AND review_id=:review")
                .param("job", job)
                .param("ws", s.workspace().getId())
                .param("review", review.getId())
                .update();
        jdbc.sql("""
            UPDATE review_item SET state='WITHHELD',reason='NOT_RUN',attempted_at=now() WHERE workspace_id=:ws AND review_id=:review AND practice_id IN (
              SELECT practice_id FROM review_item WHERE workspace_id=:ws AND review_id=:review
              ORDER BY practice_id LIMIT :ended)
            """)
                .param("ws", s.workspace().getId())
                .param("review", review.getId())
                .param("ended", ended)
                .update();
        return review;
    }

    /**
     * A queued review of one person's work whose job lists its assignments, as a real job does, so the queue can tell
     * whose work waits.
     */
    @Transactional
    public Review queuedReviewOfOnePerson(Scenario s, long developer) {
        var review = continuingReview(s, developer, 0, 2);
        var assignments = jdbc.sql(
                        "SELECT practice_id, item_id FROM review_item WHERE workspace_id=:ws AND review_id=:review")
                .param("ws", s.workspace().getId())
                .param("review", review.getId())
                .query((row, index) -> Map.of(
                        "reviewId", review.getId().toString(),
                        "practiceId", row.getLong(1),
                        "itemId", row.getLong(2)))
                .list();
        jdbc.sql("UPDATE review_job SET input = jsonb_set(input, '{assignments}', CAST(:assignments AS jsonb))"
                        + " WHERE workspace_id=:ws AND review_id=:review")
                .param("assignments", json.writeValueAsString(assignments))
                .param("ws", s.workspace().getId())
                .param("review", review.getId())
                .update();
        return review;
    }

    /** The same, on the review that recorded {@code result}. */
    @Transactional
    public void withheldAtCreation(Scenario s, Result result) {
        withheldAtCreation(
                s,
                reviews.findByIdAndWorkspaceId(result.getReviewId(), result.getWorkspaceId())
                        .orElseThrow());
    }

    /** A practice that the review withheld when it was created, before any attempt, as readiness does. */
    @Transactional
    public void withheldAtCreation(Scenario s, Review review) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                s.workspace().getId(),
                "s5-practice-" + UUID.randomUUID().toString().substring(0, 8),
                s.practice().getKind(),
                DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), AboutRole.ASSIGNEE),
                null,
                0,
                s.account().getId()));
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(ReviewPracticeStatus.QUEUED)
                .itemsListed(1)
                .listingComplete(true)
                .captureDecision(json.createObjectNode())
                .method(method())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemPath(s.item().getPath())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.WITHHELD)
                .reason("OCCASION_EVIDENCE_UNAVAILABLE")
                .detail(json.createObjectNode())
                .build());
    }

    ReviewMethod method() {
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        String digest = jdbc.sql("SELECT review_model_digest(CAST(:models AS jsonb))")
                .param("models", json.writeValueAsString(slots))
                .query(String.class)
                .single();
        return new ReviewMethod(1, digest, slots, ReviewEngineBuild.CURRENT.digest());
    }

    @Transactional
    public ResultMark mark(Result result, ResultMarkKind kind, long account) {
        return marks.saveAndFlush(ResultMark.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .resultId(result.getId())
                .kind(kind)
                .reason("Recorded review decision")
                .createdById(account)
                .createdAt(result.getRecordedAt())
                .build());
    }

    @Transactional
    public UUID job(Result result) {
        return job(result, null);
    }

    /** A completed job of the result's review, whose run became available at {@code availableAt}, or now. */
    @Transactional
    public UUID job(Result result, @Nullable Instant availableAt) {
        return job(result, availableAt, 1);
    }

    @Transactional
    public UUID job(Result result, @Nullable Instant availableAt, int attempt) {
        return job(result.getWorkspaceId(), assignment(result), result.getRecordedAt(), availableAt, attempt);
    }

    /** Saved trials have a job and an assignment but no result. */
    @Transactional
    public UUID job(long workspace, ReviewAssignmentId assignment) {
        return job(workspace, assignment, Instant.now(), null, 1);
    }

    private UUID job(
            long workspace, ReviewAssignmentId assignment, Instant at, @Nullable Instant availableAt, int attempt) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,config_snapshot,submitted_at,started_at,completed_at)
            VALUES(:id,:review,:ws,'COMPLETED',:run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run),'DONE',:trace,CAST(:input AS jsonb),'{}'::jsonb,:at,:at,:at)
            """)
                .param("id", id)
                .param(
                        "run",
                        RuntimeJobTestData.insertRun(
                                jdbc, workspace, assignment.reviewId(), "COMPLETED", attempt, availableAt))
                .param("review", assignment.reviewId())
                .param("ws", workspace)
                .param("trace", id.toString().replace("-", ""))
                .param("input", jobInput(workspace, assignment))
                .param("at", Timestamp.from(at))
                .update();
        return id;
    }

    private static @Nullable ReviewStopReason stopReason(ReviewStatus status) {
        return switch (status) {
            case QUEUED, RUNNING, COMPLETE -> null;
            case PARTIAL -> ReviewStopReason.EXECUTION_INCOMPLETE;
            case FAILED -> ReviewStopReason.EXECUTION_FAILED;
            case CANCELLED -> ReviewStopReason.CANCELLED;
        };
    }

    /** An unfinished job of the result's review: QUEUED (waiting, or held by {@code hold}) or RUNNING. */
    @Transactional
    public UUID activeJob(Result result, String status, @Nullable AgentRunHold hold) {
        var id = UUID.randomUUID();
        UUID run = RuntimeJobTestData.insertRun(jdbc, result.getWorkspaceId(), result.getReviewId(), status, 0);
        if (hold != null)
            jdbc.sql("UPDATE agent_run SET hold_reason=:hold WHERE id=:run AND state='QUEUED'")
                    .param("hold", hold.name())
                    .param("run", run)
                    .update();
        jdbc.sql("""
            INSERT INTO review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,config_snapshot,submitted_at,started_at)
            VALUES(:id,:review,:ws,:status,:run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run),'NONE',:trace,CAST(:input AS jsonb),'{}'::jsonb,:at,:started)
            """)
                .param("id", id)
                .param("run", run)
                .param("review", result.getReviewId())
                .param("ws", result.getWorkspaceId())
                .param("status", status)
                .param("trace", id.toString().replace("-", ""))
                .param("input", jobInput(result.getWorkspaceId(), assignment(result)))
                .param("at", Timestamp.from(result.getRecordedAt()))
                .param(
                        "started",
                        "RUNNING".equals(status) ? Timestamp.from(result.getRecordedAt()) : null,
                        Types.TIMESTAMP)
                .update();
        return id;
    }

    /** The job input the worker reads: the review's item and its one assignment. */
    private String jobInput(long workspace, ReviewAssignmentId assignment) {
        return json.writeValueAsString(Map.of(
                "itemId",
                reviews.findByIdAndWorkspaceId(assignment.reviewId(), workspace)
                        .orElseThrow()
                        .getItemId(),
                "assignments",
                List.of(assignment)));
    }

    private static ReviewAssignmentId assignment(Result result) {
        return new ReviewAssignmentId(result.getReviewId(), result.getPracticeId(), result.getItemId());
    }

    @Transactional
    public void end(Result result, Instant at) {
        var saved = results.findByIdAndWorkspaceId(result.getId(), result.getWorkspaceId())
                .orElseThrow();
        saved.end(ResultEndReason.REPLACED, at);
        results.saveAndFlush(saved);
    }

    /**
     * Stores the digest of the quote that the result and its problems cite, as admission does, so that a new delivery
     * may send them.
     */
    @Transactional
    public void digestQuotes(Result result) {
        String digest = CitationVerification.quoteDigest("changed();");
        // Only admission writes citations. Keep the guard on for every other write.
        jdbcTemplate.execute("SET LOCAL session_replication_role=replica");
        jdbcTemplate.update(
                "UPDATE result SET evidence=replace(evidence::text,repeat('b',64),?)::jsonb WHERE workspace_id=? AND id=?",
                digest,
                result.getWorkspaceId(),
                result.getId());
        jdbcTemplate.update(
                "UPDATE problem SET citations=replace(citations::text,repeat('b',64),?)::jsonb"
                        + " WHERE workspace_id=? AND result_id=?",
                digest,
                result.getWorkspaceId(),
                result.getId());
        jdbcTemplate.execute("SET LOCAL session_replication_role=origin");
    }

    public static String memberToken(Scenario scenario) {
        return "mock-jwt-member-" + scenario.account().getId();
    }

    public void freeze(Review review, @Nullable Long person, Practice practice) {
        if (person == null) return;
        var role = jdbc.sql("SELECT definition->>'about' FROM practice_version WHERE id=:id")
                .param("id", practice.getCurrentVersion().getId())
                .query(String.class)
                .optional()
                .orElse(null);
        if (role != null) freeze(review.getWorkspaceId(), review.getId(), person, AboutRole.valueOf(role));
    }

    public void freeze(long workspaceId, UUID reviewId, long person, AboutRole role) {
        ReviewPeopleFixtures.name(jdbcTemplate, reviewId, person, role);
    }
}
