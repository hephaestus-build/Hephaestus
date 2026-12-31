package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.StoredResults;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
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
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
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
    private final StoredResults stored;
    private final ResultMarkRepository marks;
    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper json;
    private final ProductItemQuery productItems;
    private final ClasspathSourceCatalogRegistry sourceCatalog;
    private final OwnerScope owners;
    private final ReviewItemCustody custodies;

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
        item.setSourceTool(WorkspaceTestFixtures.toolOf(kind.value()));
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
        if (connectionId == null) {
            item.setSourceTool(WorkspaceTestFixtures.toolOf(kind.value()));
        } else {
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
        if (connectionId != null) {
            jdbc.sql("SELECT item_connect(:ws, :item, :connection)")
                    .param("ws", s.workspace().getId())
                    .param("item", item.getId())
                    .param("connection", connectionId)
                    .query(Boolean.class)
                    .single();
        }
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

    public JsonNode capturedSources(Scenario scenario, Set<SourceKind> kinds) {
        var item = productItems.require(
                scenario.workspace().getId(), scenario.item().getId());
        var sources = productItems.read(item, kinds, null, null).fingerprints();
        var facts = json.createObjectNode();
        var fingerprints = facts.putObject("sourceFingerprints");
        sources.forEach((kind, fingerprint) -> fingerprints.put(kind.value(), fingerprint));
        return facts;
    }

    /** {@code result} as its review admits it, without citations and problems. */
    public static AdmittedResultSnapshot admitted(Result result) {
        var candidate = new ResultCandidate(
                result.getPracticeId(),
                Objects.requireNonNull(result.getPracticeVersionId()),
                result.getItemId(),
                Objects.requireNonNull(result.getRevision()),
                result.about(),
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
        return resultWithoutPerson(s, outcome, at, null);
    }

    /** A result that names no person, with its capture receipt retained on the judged item. */
    @Transactional
    public Result resultWithoutPerson(Scenario s, ResultOutcome outcome, Instant at, @Nullable HistoryCustody custody) {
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
                custody);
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
                .status(ReviewPracticeStatus.DONE)
                .captureDecision(declaredSources == null ? capturedSources(s) : capturedSources(s, declaredSources))
                .method(method())
                .build());
        var member = reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
                .itemVersion(review.getItemVersion())
                .state(ReviewItemState.LISTED)
                .detail(custody == null ? null : json.createObjectNode().set("custody", json.valueToTree(custody)))
                .build());
        freeze(review, person, s.practice());
        var result = stored.store(
                s.workspace().getId(),
                review.getId(),
                s.item().getKind().value(),
                answer(s, itemVersion, outcome, person == null ? About.WORK : about(person, s.practice()), coverage),
                copyId,
                recordedAt);
        member.judge();
        member.setAttemptedAt(recordedAt);
        reviewItems.saveAndFlush(member);
        return result;
    }

    /** What a workflow concluded about the scenario's work, with one quote, and with one problem when it is Not met. */
    public static ResultCandidate answer(
            Scenario s, String revision, ResultOutcome outcome, About about, @Nullable WorkflowFacts facts) {
        var quote = quote("changed();");
        var problem = new ProblemCandidate(
                0,
                "problem-1",
                Severity.MAJOR,
                "A recorded problem",
                "The captured change introduces the problem.",
                List.of(quote),
                new IntroducedBasis(0, "The change introduces this problem."),
                "Adjust the changed branch.");
        return new ResultCandidate(
                s.practice().getId(),
                Objects.requireNonNull(s.practice().getCurrentVersion().getId()),
                s.item().getId(),
                revision,
                about,
                outcome,
                "Recorded result",
                "The captured change supports this result.",
                new ResultEvidence(
                        List.of(quote),
                        null,
                        outcome == ResultOutcome.DOES_NOT_APPLY
                                ? new InapplicabilityWarrant(
                                        List.of(quote.sourceKind()),
                                        "This practice requires a matching change.",
                                        "The captured work has no matching change.",
                                        null)
                                : null,
                        outcome == ResultOutcome.COULD_NOT_DETERMINE
                                ? List.of(new OpenQuestion(
                                        "Does the changed branch cover this case?",
                                        "A focused execution would settle it.",
                                        null))
                                : List.of()),
                null,
                facts,
                outcome == ResultOutcome.NOT_MET ? List.of(problem) : List.of());
    }

    /** A verified quote of the scenario's change. */
    public static EvidenceCitation quote(String text) {
        return new EvidenceCitation(
                new SourceKind("scm.pull-request.diff"),
                "inputs/sources/scm/diff.patch",
                "src/Main.java",
                CitationSide.NEW,
                "commit-1",
                1,
                1,
                text,
                new CitationProof(
                        CitationVerificationStatus.VERIFIED, "a".repeat(64), CitationVerification.quoteDigest(text)),
                null);
    }

    /** A result about {@code person}, in the role that the practice is about. */
    public About about(long person, Practice practice) {
        return About.account(person, Objects.requireNonNullElse(role(practice), AboutRole.AUTHOR.name()));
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
                .status(ReviewPracticeStatus.QUEUED)
                .captureDecision(json.createObjectNode())
                .method(method())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(s.practice().getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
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
                    .status(ReviewPracticeStatus.QUEUED)
                    .captureDecision(json.createObjectNode())
                    .method(method())
                    .build());
            reviewItems.saveAndFlush(ReviewItem.builder()
                    .workspaceId(s.workspace().getId())
                    .reviewId(review.getId())
                    .practiceId(practice.getId())
                    .itemId(s.item().getId())
                    .itemKind(s.item().getKind().value())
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
                .status(ReviewPracticeStatus.QUEUED)
                .captureDecision(json.createObjectNode())
                .method(method())
                .build());
        reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(s.workspace().getId())
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .itemId(s.item().getId())
                .itemKind(s.item().getKind().value())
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

    /** Lets the result see another problem than {@code problemId}, at the next position, with the same quotes. */
    public static UUID seeAnotherProblem(JdbcTemplate jdbc, UUID resultId, UUID problemId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
            WITH other AS (
              INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p)
                || jsonb_build_object('id', gen_random_uuid()::text, 'key', 'key:other'))).*
              FROM problem p WHERE p.id = ? RETURNING id),
            seen AS (
              INSERT INTO sighting SELECT (jsonb_populate_record(NULL::sighting, to_jsonb(s)
                || jsonb_build_object('problem_id', other.id::text, 'position', 1))).*
              FROM sighting s, other WHERE s.result_id = ? AND s.problem_id = ? RETURNING problem_id, result_id)
            INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(e)
              || jsonb_build_object('id', gen_random_uuid()::text, 'problem_id', seen.problem_id::text, 'ordinal',
                (SELECT max(ordinal) + 1 FROM evidence last WHERE last.result_id = e.result_id)))).*
            FROM evidence e JOIN seen ON seen.result_id = e.result_id
            WHERE e.problem_id = ? RETURNING problem_id
            """, UUID.class, problemId, resultId, problemId, problemId));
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

    /** Stores on the review item of the result whose words its review copied. */
    @Transactional
    public void recordCustody(Result result, HistoryCustody custody) {
        var member = reviewItems
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        result.getWorkspaceId(), result.getReviewId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        var detail = json.createObjectNode();
        custodies.record(member, detail, custody);
        member.setDetail(detail);
        reviewItems.saveAndFlush(member);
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

    /**
     * A run of the review. It waits until {@code startedAt} and is open until {@code endedAt}, so the queue and the
     * timing read it from its times alone.
     */
    @Transactional
    public UUID run(
            long workspace, UUID review, Instant queuedAt, @Nullable Instant startedAt, @Nullable Instant endedAt) {
        owners.ofWorkspaceJob(workspace);
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                queued_at,start_ack_at,ended_at,last_position)
            VALUES(:ws,:review,:id,'{}','[]',:queued,:started,:ended,0)
            """)
                .param("ws", workspace)
                .param("review", review)
                .param("id", id)
                .param("queued", Timestamp.from(queuedAt))
                .param("started", startedAt == null ? null : Timestamp.from(startedAt), Types.TIMESTAMP)
                .param("ended", endedAt == null ? null : Timestamp.from(endedAt), Types.TIMESTAMP)
                .update();
        return id;
    }

    /** Gives a started review its open run. A review that has one keeps it. */
    @Transactional
    public void openRun(Review review) {
        owners.ofWorkspaceJob(review.getWorkspaceId());
        boolean open = jdbc.sql(
                        "SELECT EXISTS(SELECT FROM review_assignment WHERE workspace_id=:ws AND review_id=:review AND ended_at IS NULL)")
                .param("ws", review.getWorkspaceId())
                .param("review", review.getId())
                .query(Boolean.class)
                .single();
        if (open) return;
        var now = Instant.now();
        run(review.getWorkspaceId(), review.getId(), now, now, null);
    }

    /** A model call that the runtime opened for the review and that has not ended. */
    @Transactional
    public UUID openCall(Review review) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,runtime_call,call_state,pricing_state,cost_usd,cost_bound_usd,occurred_at,started_at)
            VALUES(:id,:ws,'RUNTIME_REVIEW','REVIEW_JOB',:run,1,:review,
                'CHAT','first','OPEN','PRICED',0,0.25,now(),now())
            """)
                .param("id", id)
                .param("ws", review.getWorkspaceId())
                .param("run", UUID.randomUUID())
                .param("review", review.getId())
                .update();
        return id;
    }

    /** A run of the review that waits since {@code since}. */
    @Transactional
    public UUID waitingRun(Review review, Instant since) {
        return run(review.getWorkspaceId(), review.getId(), since, null, null);
    }

    /** An unfinished job of the result's review: QUEUED or RUNNING. */
    @Transactional
    public UUID activeJob(Result result, String status) {
        var id = UUID.randomUUID();
        UUID run = RuntimeJobTestData.insertRun(jdbc, result.getWorkspaceId(), result.getReviewId(), status, 0);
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

    public static String memberToken(Scenario scenario) {
        return "mock-jwt-member-" + scenario.account().getId();
    }

    public void freeze(Review review, @Nullable Long person, Practice practice) {
        if (person == null) return;
        var role = role(practice);
        if (role != null) freeze(review.getWorkspaceId(), review.getId(), person, AboutRole.valueOf(role));
    }

    private @Nullable String role(Practice practice) {
        return jdbc.sql("SELECT definition->>'about' FROM practice_version WHERE id=:id")
                .param("id", practice.getCurrentVersion().getId())
                .query(String.class)
                .optional()
                .orElse(null);
    }

    public void freeze(long workspaceId, UUID reviewId, long person, AboutRole role) {
        ReviewPeopleFixtures.name(jdbcTemplate, reviewId, person, role);
    }
}
