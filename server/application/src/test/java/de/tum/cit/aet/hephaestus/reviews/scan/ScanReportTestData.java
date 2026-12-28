package de.tum.cit.aet.hephaestus.reviews.scan;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.version.ScanDefinition;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@TestComponent
@RequiredArgsConstructor
public class ScanReportTestData {
    private final ReviewIntegrationData data;
    private final ItemRepository items;
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository members;
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final ScanReportService reports;
    private final PracticeVersionService versions;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final IdentityProviderRepository providers;
    private final RepositoryRepository repositories;
    private final RepositoryToMonitorRepository monitors;
    private final ConnectionRepository connections;

    public record Scenario(ReviewIntegrationData.Scenario owner, Item repository, Item file) {}

    @Transactional
    public Scenario scenario() {
        return scenario(null);
    }

    /** The same, but the repository item names the GitHub repository {@code nameWithOwner}, so a scan can export. */
    @Transactional
    public Scenario scenarioWithSource(String nameWithOwner) {
        var row = new Repository();
        row.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        row.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        row.setName("scanned");
        row.setNameWithOwner(nameWithOwner);
        row.setHtmlUrl("https://github.com/" + nameWithOwner);
        row.setDefaultBranch("main");
        row.setVisibility(Repository.Visibility.PUBLIC);
        var repository = repositories.saveAndFlush(row);
        var scenario = scenario(repository.getId());
        confirmPublic(scenario, repository);
        return scenario;
    }

    /**
     * The workspace's monitor of the repository, whose last sync confirmed it public now: the repository counts as public
     * on the provider ({@code PublicRepositoryVisibility}).
     */
    private void confirmPublic(Scenario scenario, Repository repository) {
        var workspace = scenario.owner().workspace();
        // Only an active connection can give a proof.
        WorkspaceTestFixtures.connectGitHubApp(
                connections, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        connections.flush();
        var monitor = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        jdbc.sql(
                        "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                                + WITH_CURRENT_ACCESS + " WHERE id=:id")
                .param("id", monitor.getId())
                .update();
    }

    private Scenario scenario(@Nullable Long repositorySource) {
        var original = DefinitionTestFixtures.definition();
        var definition = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                null,
                original.about(),
                original.reads(),
                original.reviewedBy(),
                original.criteria(),
                null,
                new ScanDefinition(
                        new ItemKind("scm.file"),
                        List.of("**/*"),
                        List.of(),
                        List.of("**/*"),
                        new PracticeReads(
                                "3.3.0",
                                List.of(new PracticeReadSource(
                                        new SourceKind("scm.repository.tree"), ReadNeed.COMPLETE)))),
                false,
                original.guidance(),
                null);
        var owner = data.scenario(definition);
        var repository = new Item();
        repository.setWorkspaceId(owner.workspace().getId());
        repository.setKind(new ItemKind("scm.repository"));
        repository.setSourceId(repositorySource == null ? owner.item().getSourceId() : repositorySource);
        repository.setCreatedAt(Instant.now().minusSeconds(7200));
        items.saveAndFlush(repository);
        var file = new Item();
        file.setWorkspaceId(owner.workspace().getId());
        file.setKind(new ItemKind("scm.file"));
        file.setParentId(repository.getId());
        file.setPath("src/Main.java");
        file.setCreatedAt(Instant.now().minusSeconds(7200));
        items.saveAndFlush(file);
        return new Scenario(owner, repository, file);
    }

    @Transactional
    public Review scan(Scenario scenario, ReviewStatus status, Instant at) {
        var key = UUID.randomUUID();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.owner().workspace().getId())
                .itemId(scenario.repository().getId())
                .itemKind(scenario.repository().getKind().value())
                .kind(ReviewKind.SCAN)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.REPOSITORY_COMMIT)
                .audience(ReviewAudience.OPERATIONAL)
                .requestedById(scenario.owner().account().getId())
                .status(status)
                .itemVersion("a".repeat(40))
                .budgetUsd(BigDecimal.ONE)
                .createdAt(at)
                .orderedAt(at)
                .completedAt(status.isTerminal() ? at : null)
                .stopReason(
                        status.isTerminal() && status != ReviewStatus.COMPLETE
                                ? status == ReviewStatus.CANCELLED
                                        ? ReviewStopReason.CANCELLED
                                        : ReviewStopReason.EXECUTION_INCOMPLETE
                                : null)
                .requestKey(key)
                .requestDigest(ProblemComparison.sha256(key.toString()))
                .checks(json.createObjectNode()
                        .put("ref", "main")
                        .put("reuse", true)
                        .put("startedAt", at.toString()))
                .inventoryReceipt(json.createObjectNode()
                        .put("complete", true)
                        .put("files", 1)
                        .put("previousFiles", 0)
                        .put("wouldRemove", 0)
                        .put("removalGuard", "NOT_NEEDED"))
                .build());
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        var digest = jdbc.sql("SELECT review_model_digest(CAST(:models AS jsonb))")
                .param("models", json.writeValueAsString(slots))
                .query(String.class)
                .single();
        assignments.saveAndFlush(ReviewPractice.builder()
                .reviewId(review.getId())
                .workspaceId(review.getWorkspaceId())
                .practiceId(scenario.owner().practice().getId())
                .practiceVersionId(
                        scenario.owner().practice().getCurrentVersion().getId())
                .level(PracticeLevel.MEMBER)
                .status(status == ReviewStatus.COMPLETE ? ReviewPracticeStatus.DONE : ReviewPracticeStatus.READY)
                .itemsListed(1)
                .listingComplete(true)
                .method(new ReviewMethod(
                        1, digest, slots, status.isTerminal() ? ReviewEngineBuild.CURRENT.digest() : null))
                .build());
        members.saveAndFlush(ReviewItem.builder()
                .workspaceId(review.getWorkspaceId())
                .reviewId(review.getId())
                .practiceId(scenario.owner().practice().getId())
                .itemId(scenario.file().getId())
                .itemKind(scenario.file().getKind().value())
                .itemPath(scenario.file().getPath())
                .itemVersion(version())
                .detail(json.createObjectNode().putNull("developerId"))
                .build());
        return review;
    }

    public static String version() {
        return "scm.file:v1:" + "b".repeat(40) + ":" + "c".repeat(64);
    }

    @Transactional
    public Result result(Scenario scenario, Review review) {
        return result(scenario, review, null);
    }

    /** A judged result of the scan's file, naming {@code developerId} as its developer, or none. */
    @Transactional
    public Result result(Scenario scenario, Review review, @Nullable Long developerId) {
        var source = new SourceKind("scm.repository.tree");
        var quote = "unsafe();";
        var hash = ProblemComparison.sha256(quote);
        var citation = new EvidenceCitation(
                source,
                "inputs/sources/tree",
                "src/Main.java",
                CitationSide.NEW,
                review.getItemVersion(),
                1,
                1,
                quote,
                new CitationProof(CitationVerificationStatus.VERIFIED, hash, hash),
                null);
        // A newer result of the pair replaces the current one, as admission does.
        jdbc.sql("UPDATE result SET ended_at=GREATEST(now(),recorded_at),end_reason='REPLACED' WHERE"
                        + " workspace_id=:ws AND practice_id=:practice AND item_id=:item AND ended_at IS NULL")
                .param("ws", review.getWorkspaceId())
                .param("practice", scenario.owner().practice().getId())
                .param("item", scenario.file().getId())
                .update();
        var result = results.saveAndFlush(Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(review.getWorkspaceId())
                .reviewId(review.getId())
                .practiceId(scenario.owner().practice().getId())
                .practiceVersionId(
                        scenario.owner().practice().getCurrentVersion().getId())
                .itemId(scenario.file().getId())
                .itemKind(scenario.file().getKind().value())
                .itemPath(scenario.file().getPath())
                .itemVersion(version())
                .developerId(developerId)
                .outcome(ResultOutcome.NOT_MET)
                .severity(Severity.MAJOR)
                .summary("Two proved problems")
                .explanation("The captured file has two problems.")
                .evidence(json.valueToTree(new ResultEvidence(List.of(citation), null, null, List.of())))
                .coverage(json.valueToTree(new HostCoverage(
                        true,
                        List.of(),
                        1,
                        0,
                        0,
                        List.of(new ReadReceipt(
                                source,
                                "inputs/sources/tree",
                                "src/Main.java",
                                version(),
                                ReadReceiptStatus.COMPLETE,
                                hash,
                                1,
                                1,
                                null,
                                null)))))
                .recordedAt(review.getCreatedAt())
                .build());
        for (int position = 0; position < 2; position++)
            problems.save(Problem.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(review.getWorkspaceId())
                    .resultId(result.getId())
                    .position(position)
                    .key("problem-" + position)
                    .severity(position == 0 ? Severity.MAJOR : Severity.MINOR)
                    .summary("Problem " + position)
                    .explanation("The captured file proves this problem.")
                    .citations(json.valueToTree(List.of(citation)))
                    .basis(json.valueToTree(new StateBasis("The file has this problem.")))
                    .build());
        var member = members.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        review.getWorkspaceId(), review.getId(), result.getPracticeId(), result.getItemId())
                .orElseThrow();
        var job = data.job(result);
        member.judge(result.getId());
        member.setJobId(job);
        member.setDetail(json.createObjectNode()
                .putNull("developerId")
                .set("custody", json.valueToTree(new HistoryCustody(true, false, List.of(), List.of(), List.of(job)))));
        members.saveAndFlush(member);
        reports.freeze(review.getWorkspaceId(), review.getId());
        return result;
    }

    /**
     * Adds to {@code review} another practice that reviews its files, with the method that the scan's first practice has:
     * done without a file, or withheld for {@code reason} and not listed yet, as planning leaves it.
     */
    @Transactional
    public Practice filePractice(Scenario scenario, Review review, @Nullable String reason) {
        var like = scenario.owner().practice();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                review.getWorkspaceId(),
                "files-" + UUID.randomUUID().toString().substring(0, 8),
                like.getKind(),
                versions.definitionOf(like.getCurrentVersion()),
                null,
                0,
                null));
        assignments.saveAndFlush(ReviewPractice.builder()
                .reviewId(review.getId())
                .workspaceId(review.getWorkspaceId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.MEMBER)
                .status(reason == null ? ReviewPracticeStatus.DONE : ReviewPracticeStatus.WITHHELD)
                .reason(reason)
                .itemsListed(reason == null ? 0 : null)
                .listingComplete(reason == null ? true : null)
                .method(assignments
                        .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(review.getWorkspaceId(), review.getId())
                        .getFirst()
                        .getMethod())
                .build());
        return practice;
    }

    /**
     * Adds to {@code review} a practice of the repository itself with its one pair on the repository at the commit.
     * When {@code notMet}, the pair is judged Not met with one keyed problem; otherwise it stays listed.
     */
    @Transactional
    public Practice repositoryPractice(Scenario scenario, Review review, boolean notMet) {
        var fixture = DefinitionTestFixtures.definition(
                new ItemKind("scm.repository"), "Run the tests", "The repository runs its tests.", null);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                review.getWorkspaceId(),
                "ci-" + UUID.randomUUID().toString().substring(0, 8),
                new ItemKind("scm.repository"),
                new PracticeDefinition(
                        fixture.name(),
                        new ReviewOn(List.of(), Map.of()),
                        null,
                        null,
                        fixture.reads(),
                        fixture.reviewedBy(),
                        fixture.criteria(),
                        null,
                        null,
                        false,
                        fixture.guidance(),
                        null),
                null,
                0,
                null));
        assignments.saveAndFlush(ReviewPractice.builder()
                .reviewId(review.getId())
                .workspaceId(review.getWorkspaceId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .level(PracticeLevel.ITEM)
                .status(notMet ? ReviewPracticeStatus.DONE : ReviewPracticeStatus.READY)
                .itemsListed(1)
                .listingComplete(true)
                .method(assignments
                        .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(review.getWorkspaceId(), review.getId())
                        .getFirst()
                        .getMethod())
                .build());
        var member = members.saveAndFlush(ReviewItem.builder()
                .workspaceId(review.getWorkspaceId())
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .itemId(scenario.repository().getId())
                .itemKind(scenario.repository().getKind().value())
                .itemPath(scenario.repository().getPath())
                .itemVersion(review.getItemVersion())
                .detail(json.createObjectNode().putNull("developerId"))
                .build());
        if (!notMet) return practice;
        var quote = "unsafe();";
        var hash = ProblemComparison.sha256(quote);
        var citation = new EvidenceCitation(
                new SourceKind("scm.repository.tree"),
                "inputs/sources/tree",
                "src/Main.java",
                CitationSide.NEW,
                review.getItemVersion(),
                1,
                1,
                quote,
                new CitationProof(CitationVerificationStatus.VERIFIED, hash, hash),
                null);
        var result = results.saveAndFlush(Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(review.getWorkspaceId())
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .itemId(scenario.repository().getId())
                .itemKind(scenario.repository().getKind().value())
                .itemPath(scenario.repository().getPath())
                .itemVersion(review.getItemVersion())
                .outcome(ResultOutcome.NOT_MET)
                .severity(Severity.MAJOR)
                .summary("The tests do not run")
                .explanation("No workflow runs the tests.")
                .evidence(json.valueToTree(new ResultEvidence(List.of(citation), null, null, List.of())))
                .coverage(json.createObjectNode())
                .recordedAt(review.getCreatedAt())
                .build());
        problems.save(Problem.builder()
                .id(UUID.randomUUID())
                .workspaceId(review.getWorkspaceId())
                .resultId(result.getId())
                .position(0)
                .key("ci-missing")
                .severity(Severity.MAJOR)
                .summary("Run the tests on every change")
                .explanation("No workflow runs the tests.")
                .citations(json.valueToTree(List.of(citation)))
                .basis(json.valueToTree(new StateBasis("No workflow runs the tests.")))
                .build());
        member.judge(result.getId());
        members.saveAndFlush(member);
        return practice;
    }

    @Transactional
    public void terminal(Review review, ReviewStatus status, @Nullable ReviewStopReason reason) {
        var stored = reviews.findByIdAndWorkspaceId(review.getId(), review.getWorkspaceId())
                .orElseThrow();
        stored.end(status, reason, Instant.now());
        reports.freeze(review.getWorkspaceId(), review.getId());
    }
}
