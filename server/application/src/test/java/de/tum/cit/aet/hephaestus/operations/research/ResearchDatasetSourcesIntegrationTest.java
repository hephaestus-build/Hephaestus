package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.consent.ResearchConsentTestSupport;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.operations.research.ResearchPseudonyms.Kind;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource.Phase;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResultRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.contract.ResearchPractices;
import de.tum.cit.aet.hephaestus.practices.contract.ResearchPractices.ResearchPractice;
import de.tum.cit.aet.hephaestus.practices.contract.ResearchPractices.ResearchVersion;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.ResearchPracticesFixture;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The parts that the owners of the research rows implement return the rows of one window, with the audience rules and
 * the redaction of their owners. A research dataset holds no result, feedback or review of a team review, even for a
 * consenting person (ADR 0167 decision 3). A review from before the audience columns stays in it.
 *
 * <p>What the dataset file says about practices is checked from the stored rows to the bytes of the file.
 */
class ResearchDatasetSourcesIntegrationTest extends BaseIntegrationTest {

    private static final ResearchDataset.StandardSource SOURCE = new ResearchDataset.StandardSource(
            ResearchDisclosureService.CATALOG_RESOURCE, "0.0.0-development", "DEVELOPMENT", null);

    private final ResearchPseudonyms keys = ResearchPseudonyms.withKey(new byte[32]);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private List<ResearchDatasetSource> sources;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ResearchDatasetRepository datasetRows;

    @Autowired
    private ResearchPractices practices;

    @Autowired
    private WorkItems workItems;

    @Autowired
    @Qualifier("bundledPracticeCatalogLoader")
    private BundledPracticeCatalogLoader catalog;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JsonMapper mapper;

    private Scenario course;
    private long workspace;
    private Instant at;

    @BeforeEach
    void setUp() {
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
        at = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS);
    }

    private List<ResearchDatasetSource> inOrder() {
        return sources.stream()
                .sorted(Comparator.comparing(ResearchDatasetSource::phase))
                .toList();
    }

    private ResearchRows read(ResearchWindow window) {
        var rows = ResearchRows.NONE;
        for (var source : inOrder()) rows = source.read(window, rows);
        return rows;
    }

    @Test
    void shouldHaveOnePartForEachPhaseFromItsOwner() {
        assertThat(sources)
                .extracting(
                        ResearchDatasetSource::phase,
                        source -> source.getClass().getName().replaceAll(".*hephaestus\\.(\\w+)\\..*", "$1"))
                .containsExactlyInAnyOrder(
                        tuple(Phase.RESULTS, "reviews"),
                        tuple(Phase.FEEDBACK, "mentor"),
                        tuple(Phase.REVIEWS, "reviews"));
    }

    @Test
    void shouldHoldNothingOfATeamReview() {
        var scm = course;
        long ws = scm.workspace().getId();
        long developer = Objects.requireNonNull(scm.account().getId());
        var teamRows = new TeamReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        var shown = data.result(scm, ResultOutcome.NOT_MET, at);
        var ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
        teamRows.readBy(ofTeam.getReviewId(), teamRows.team(ws, developer));
        var shownFeedback = teamRows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        var teamFeedback = teamRows.feedback(ofTeam.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        // The dataset's own team filter, behind the basis trigger: feedback of a shown review resting on a team result.
        var restsOnTeam = teamRows.feedbackAcrossTheBoundary(
                shown.getReviewId(), ofTeam, "CONVERSATION", "DELIVERED", null, true);

        var rows = read(new ResearchWindow(
                ws, List.of(developer), at.minusSeconds(600), Instant.now().plusSeconds(600)));

        assertThat(rows.results()).extracting(ResultRow::id).containsExactly(shown.getId());
        assertThat(rows.feedback())
                .extracting(FeedbackRow::id)
                .containsExactly(shownFeedback)
                .doesNotContain(teamFeedback, restsOnTeam);
        assertThat(rows.reviews()).extracting(ReviewRow::id).containsExactly(shown.getReviewId());
    }

    @Test
    void shouldReadTheRowsOfEachOwnerForTheAccountsOfTheWindowOnly() {
        var scm = course;
        long ws = scm.workspace().getId();
        long developer = Objects.requireNonNull(scm.account().getId());
        var other = data.member(ws);
        var at = Instant.now().minusSeconds(3600);
        var own = data.result(scm, ResultOutcome.NOT_MET, at);
        var ownFeedback = new TeamReviewRows(jdbc).feedback(own.getReviewId(), own, "ON_WORK", "DELIVERED", null, true);
        var window = new ResearchWindow(
                ws, List.of(developer), at.minusSeconds(600), Instant.now().plusSeconds(600));
        var rows = read(window);

        assertThat(rows.results()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(own.getId());
            assertThat(row.developerId()).isEqualTo(developer);
        });
        assertThat(rows.feedback()).extracting(FeedbackRow::id).containsExactly(ownFeedback);
        assertThat(rows.basis()).extracting(ResearchRows.BasisRow::feedbackId).containsOnly(ownFeedback);
        assertThat(rows.reviews()).extracting(ReviewRow::id).containsExactly(own.getReviewId());

        var nobody = read(
                new ResearchWindow(ws, List.of(Objects.requireNonNull(other.getId())), window.from(), window.to()));
        assertThat(nobody.results()).isEmpty();
        assertThat(nobody.feedback()).isEmpty();
        assertThat(nobody.reviews()).isEmpty();
    }

    @Test
    void shouldRefuseAWindowThatHoldsTooManyRecords() {
        var window = new ResearchWindow(1L, List.of(), Instant.EPOCH, Instant.now());

        window.requireWithin(ResearchWindow.Limit.RESULTS, ResearchWindow.Limit.RESULTS.rows());
        assertThatThrownBy(() -> window.requireWithin(ResearchWindow.Limit.RESULTS, 200_001L))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> window.requireWithin(ResearchWindow.Limit.FEEDBACK, 100_001L))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldWriteEachNamedPracticeVersionAndStandardOnceInTheOrderOfTheirKeys() {
        participates(course.account());
        var shipped = shippedForThisWork();
        assertThat(shipped).hasSizeGreaterThanOrEqualTo(5);
        var expected = new Expected();
        Result own = data.result(course, ResultOutcome.MET, at);
        expected.other(course.practice());
        for (var entry : shipped.subList(0, 3)) {
            var unchanged = practice(entry.slug(), entry.definition());
            data.result(with(unchanged), ResultOutcome.MET, at);
            expected.unchanged(unchanged, entry);
        }
        var changed = practice(shipped.get(3).slug(), DefinitionTestFixtures.definition());
        data.result(with(changed), ResultOutcome.NOT_MET, at);
        expected.changed(changed, shipped.get(3).slug());
        var retired = practice("research-retired-slug", DefinitionTestFixtures.definition());
        data.result(with(retired), ResultOutcome.MET, at);
        expected.other(retired);
        // The review names this practice, but it gave no result for it.
        var withoutResult = practice(shipped.get(4).slug(), shipped.get(4).definition());
        assign(own, withoutResult);
        expected.unchanged(withoutResult, shipped.get(4));
        // Nobody who takes part has a result or a review of these two.
        practice(null, DefinitionTestFixtures.definition());
        data.result(
                new Scenario(
                        course.workspace(),
                        data.member(workspace),
                        practice(null, DefinitionTestFixtures.definition()),
                        course.item()),
                ResultOutcome.MET,
                at);

        var item = new ResearchDataset.Item(
                keys.key(Kind.ITEM, Objects.requireNonNull(course.item().getId())),
                course.item().getKind().value());
        assertThat(file(workItems)).contains(expected.json(), "\"items\":" + mapper.writeValueAsString(List.of(item)));
    }

    @Test
    void shouldIncludeRemovedItemsButOnlyForTheRequestedWorkspaceAndIds() {
        var other = data.inAnotherWorkspace(course);
        long own = Objects.requireNonNull(course.item().getId());
        long foreign = Objects.requireNonNull(other.item().getId());
        data.onOtherWork(course);
        jdbc.sql("UPDATE item SET removed_at = now() WHERE workspace_id = ? AND id = ?")
                .params(workspace, own)
                .update();

        assertThat(workItems.kinds(workspace, Set.of(own, foreign, -1L)))
                .containsOnlyKeys(own)
                .containsEntry(own, course.item().getKind().value());
        assertThat(workItems.kinds(workspace, Set.of())).isEmpty();
    }

    @Test
    void shouldAnswerOnlyForThePracticesAndVersionsOfTheWorkspace() {
        var other = data.inAnotherWorkspace(course);
        long own = Objects.requireNonNull(course.practice().getId());
        long ownVersion = version(course.practice());
        long foreign = Objects.requireNonNull(other.practice().getId());
        long foreignVersion = version(other.practice());

        assertThat(practices.practices(workspace, Set.of(own, foreign)))
                .containsExactly(new ResearchPractice(own, null));
        assertThat(practices.versions(workspace, Set.of(ownVersion, foreignVersion)))
                .extracting(ResearchVersion::id, ResearchVersion::practiceId)
                .containsExactly(tuple(ownVersion, own));
        assertThat(practices.practices(workspace, Set.of())).isEmpty();
        assertThat(practices.versions(workspace, Set.of())).isEmpty();
    }

    @Test
    void shouldRefuseAnExportWhenAnItemIsMissing() {
        participates(course.account());
        data.result(course, ResultOutcome.MET, at);

        assertThatThrownBy(() -> file(mock(WorkItems.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The research dataset could not resolve its items.");
    }

    private String file(WorkItems items) {
        var reader = new ResearchDatasetReader(
                datasetRows,
                ResearchConsentTestSupport.forOrganization(context, "AET"),
                sources,
                ResearchPracticesFixture.with(catalog, context),
                items);
        var from = at.minus(1, ChronoUnit.DAYS);
        var to = at.plus(1, ChronoUnit.DAYS);
        var template = new TransactionTemplate(transactions);
        template.setReadOnly(true);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var snapshot = Objects.requireNonNull(template.execute(status -> reader.read(workspace, from, to)));
        var assembled = ResearchDatasetAssembler.assemble(
                snapshot, new UUID(0, 1), from, to, at.plus(30, ChronoUnit.DAYS), 1, SOURCE, keys);
        return new String(mapper.writeValueAsBytes(assembled.dataset()), StandardCharsets.UTF_8);
    }

    private record Shipped(String slug, PracticeDefinition definition) {}

    private List<Shipped> shippedForThisWork() {
        return catalog.catalog().practices().stream()
                .filter(entry -> entry.definition().kind().equals(course.item().getKind()))
                .map(entry -> new Shipped(entry.slug(), entry.definition().definition()))
                .toList();
    }

    private Practice practice(@Nullable String catalogSlug, PracticeDefinition definition) {
        Practice practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "research-" + UUID.randomUUID(),
                course.item().getKind(),
                definition,
                null,
                0,
                course.account().getId(),
                PracticeState.ACTIVE,
                catalogSlug));
        // create() does not store the catalog slug. PracticeService writes both catalog columns after it.
        if (catalogSlug != null)
            jdbc.sql("UPDATE practice SET catalog_slug=?, catalog_base=CAST(? AS jsonb) WHERE id=?")
                    .params(
                            catalogSlug,
                            mapper.writeValueAsString(
                                    catalog.catalog().practices().getFirst().definition()),
                            Objects.requireNonNull(practice.getId()))
                    .update();
        return practice;
    }

    private Scenario with(Practice practice) {
        return new Scenario(course.workspace(), course.account(), practice, course.item());
    }

    private static long version(Practice practice) {
        return Objects.requireNonNull(practice.getCurrentVersion().getId());
    }

    private void assign(Result own, Practice practice) {
        jdbc.sql("INSERT INTO"
                        + " review_practice(review_id,workspace_id,practice_id,practice_version_id,status,items_listed,listing_complete,capture_decision,method,level)"
                        + " SELECT review_id,workspace_id,?,?,status,items_listed,listing_complete,capture_decision,method,level"
                        + " FROM review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?")
                .params(practice.getId(), version(practice), workspace, own.getReviewId(), own.getPracticeId())
                .update();
    }

    private void participates(Account account) {
        jdbc.sql("INSERT INTO"
                        + " consent_decision(account_id,purpose,granted,mechanism,notice_version,research_organization,occurred_at)"
                        + " VALUES (?,'RESEARCH_PARTICIPATION',true,'ACCOUNT_SETTINGS',?,'AET',?)")
                .params(
                        Objects.requireNonNull(account.getId()),
                        ResearchConsentTestSupport.wordingVersion(),
                        Timestamp.from(at.minus(10, ChronoUnit.DAYS)))
                .update();
    }

    /** The part of the file about practices, written from what the test created and not from what the reader returned. */
    private final class Expected {
        private final List<ResearchDataset.Standard> standards = new ArrayList<>();
        private final List<ResearchDataset.Practice> practices = new ArrayList<>();
        private final List<ResearchDataset.PracticeVersion> practiceVersions = new ArrayList<>();

        void unchanged(Practice practice, Shipped shipped) {
            String digest = jdbc.sql("SELECT review_digest FROM practice_version WHERE id=?")
                    .param(version(practice))
                    .query(String.class)
                    .single();
            standards.add(new ResearchDataset.Standard(
                    shipped.slug(), digest, shipped.definition().criteria(), SOURCE));
            add(practice, "BUNDLED_CATALOG", shipped.slug(), "MATCHES_EXPORTING_BUNDLE", shipped.slug());
        }

        void changed(Practice practice, String slug) {
            add(practice, "BUNDLED_CATALOG", slug, "NOT_MATCHED", null);
        }

        void other(Practice practice) {
            add(practice, "OTHER", null, "NOT_MATCHED", null);
        }

        private void add(
                Practice practice,
                String origin,
                @Nullable String slug,
                String reviewDefinition,
                @Nullable String standard) {
            String key = keys.key(Kind.PRACTICE, Objects.requireNonNull(practice.getId()));
            practices.add(new ResearchDataset.Practice(key, origin, slug));
            practiceVersions.add(new ResearchDataset.PracticeVersion(
                    keys.key(Kind.PRACTICE_VERSION, version(practice)), key, reviewDefinition, standard));
        }

        String json() {
            standards.sort(Comparator.comparing(ResearchDataset.Standard::slug));
            practices.sort(Comparator.comparing(ResearchDataset.Practice::key));
            practiceVersions.sort(Comparator.comparing(ResearchDataset.PracticeVersion::key));
            return "\"standards\":" + mapper.writeValueAsString(standards) + ",\"practices\":"
                    + mapper.writeValueAsString(practices) + ",\"practiceVersions\":"
                    + mapper.writeValueAsString(practiceVersions) + ",";
        }
    }
}
