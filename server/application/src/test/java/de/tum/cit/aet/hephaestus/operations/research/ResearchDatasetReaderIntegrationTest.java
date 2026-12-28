package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.auth.consent.ResearchConsentTestSupport;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures.BasisRow;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.ResearchPseudonyms.Kind;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ResearchPractice;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ResearchVersion;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults.ResultRow;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewRow;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.BeanFactoryTransactionAttributeSourceAdvisor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the reader gets from the owners of the research rows, with their audience rules, from one state of the database. A research dataset holds no result, feedback or review of a team review, even for a
 * consenting person (ADR 0167 decision 3). A review from before the audience columns stays in it.
 *
 * <p>What the dataset file says about practices is checked from the stored rows to the bytes of the file.
 */
class ResearchDatasetReaderIntegrationTest extends BaseIntegrationTest {

    private static final ResearchDataset.StandardSource SOURCE = new ResearchDataset.StandardSource(
            ResearchDisclosureService.CATALOG_RESOURCE, "0.0.0-development", "DEVELOPMENT", null);

    private final ResearchPseudonyms keys = ResearchPseudonyms.withKey(new byte[32]);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResearchResults results;

    @Autowired
    private MentorFigures mentor;

    @Autowired
    private Reviews reviews;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ResearchDatasetRepository datasetRows;

    @Autowired
    private MembershipPageQuery members;

    @Autowired
    private FeedbackPractices practices;

    @Autowired
    private WorkItems workItems;

    @Autowired
    private BundledPracticeCatalogLoader catalog;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private WorkflowVersionService packages;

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

    /** The rows of the hour before and the ten minutes after now, for the people who take part. */
    private ResearchRows recentRows() {
        return reader(results, mentor, workItems)
                .read(workspace, Instant.now().minusSeconds(4200), Instant.now().plusSeconds(600))
                .rows();
    }

    @Test
    void shouldHoldNothingOfATeamReview() {
        var scm = course;
        long ws = workspace;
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

        participates(scm.account());
        var rows = recentRows();

        assertThat(rows.results()).extracting(ResultRow::id).containsExactly(shown.getId());
        assertThat(rows.feedback())
                .extracting(FeedbackRow::id)
                .containsExactly(shownFeedback)
                .doesNotContain(teamFeedback, restsOnTeam);
        assertThat(rows.reviews()).extracting(ReviewRow::id).containsExactly(shown.getReviewId());
    }

    @Test
    void shouldReadTheRowsOfThePeopleWhoTakePartOnly() {
        long developer = Objects.requireNonNull(course.account().getId());
        var recently = Instant.now().minusSeconds(3600);
        var own = data.result(course, ResultOutcome.NOT_MET, recently);
        var rows = new TeamReviewRows(jdbc);
        var ownFeedback = rows.feedback(own.getReviewId(), own, "ON_WORK", "DELIVERED", null, true);
        var ofAnother = data.result(
                new Scenario(
                        course.workspace(),
                        data.member(workspace),
                        course.practice(),
                        data.onOtherWork(course).item()),
                ResultOutcome.NOT_MET,
                recently);
        rows.feedback(ofAnother.getReviewId(), ofAnother, "ON_WORK", "DELIVERED", null, true);

        var nobody = recentRows();
        assertThat(nobody.results()).isEmpty();
        assertThat(nobody.feedback()).isEmpty();
        assertThat(nobody.reviews()).isEmpty();

        participates(course.account());
        var read = recentRows();
        assertThat(read.results())
                .extracting(ResultRow::id, ResultRow::developerId)
                .containsExactly(tuple(own.getId(), developer));
        assertThat(read.feedback()).extracting(FeedbackRow::id).containsExactly(ownFeedback);
        assertThat(read.basis()).extracting(BasisRow::feedbackId).containsOnly(ownFeedback);
        assertThat(read.reviews()).extracting(ReviewRow::id).containsExactly(own.getReviewId());
    }

    @Test
    void shouldReadOneStateOfTheDatabaseFromAllOwners() {
        participates(course.account());
        var result = data.result(course, ResultOutcome.NOT_MET, Instant.now().minusSeconds(3600));
        var before =
                new TeamReviewRows(jdbc).feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true);
        var another = new TransactionTemplate(transactions);
        another.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // Between the answer of Reviews and the answer of the Mentor, somebody else commits a change.
        ResearchResults changing = (workspaceId, accounts, from, to, limit) -> {
            var found = results.read(workspaceId, accounts, from, to, limit);
            another.executeWithoutResult(status -> jdbc.sql(
                            "UPDATE feedback SET created_at = '2001-01-01' WHERE workspace_id = ? AND id = ?")
                    .params(workspace, before)
                    .update());
            return found;
        };

        var read = reader(changing, mentor, workItems)
                .read(workspace, Instant.now().minusSeconds(4200), Instant.now().plusSeconds(600));

        assertThat(read.rows().feedback()).extracting(FeedbackRow::id).containsExactly(before);
        assertThat(recentRows().feedback()).as("the change is committed").isEmpty();
    }

    @Test
    void shouldRefuseAWindowThatHoldsMoreThanAnExportMayHold() {
        ResearchResults tooManyResults = (workspaceId, accounts, from, to, limit) -> {
            assertThat(limit).isEqualTo(200_000);
            return Optional.empty();
        };
        // It answers empty by itself.
        var tooMuchFeedback = mock(MentorFigures.class);

        for (var reader :
                List.of(reader(tooManyResults, mentor, workItems), reader(results, tooMuchFeedback, workItems))) {
            assertThatThrownBy(() -> reader.read(workspace, at, at.plusSeconds(60)))
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(refused.getReason())
                                .isEqualTo("The window holds too many records. Choose a shorter window.");
                    });
        }
        verify(tooMuchFeedback).forResearch(anyLong(), any(), any(), any(), eq(100_000));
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
            var unchanged = practice(entry.slug(), entry.definition(), entry.workflow());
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
        var withoutResult = practice(
                shipped.get(4).slug(),
                shipped.get(4).definition(),
                shipped.get(4).workflow());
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

        assertThat(practices
                        .bundleMatches(workspace, Set.of(own, foreign), Set.of())
                        .practices())
                .containsExactly(new ResearchPractice(own, null));
        assertThat(practices
                        .bundleMatches(workspace, Set.of(), Set.of(ownVersion, foreignVersion))
                        .versions())
                .extracting(ResearchVersion::id, ResearchVersion::practiceId)
                .containsExactly(tuple(ownVersion, own));
        assertThat(practices.bundleMatches(workspace, Set.of(), Set.of()).practices())
                .isEmpty();
        assertThat(practices.bundleMatches(workspace, Set.of(), Set.of()).versions())
                .isEmpty();
    }

    @Test
    void shouldRefuseAnExportWhenAnItemIsMissing() {
        participates(course.account());
        data.result(course, ResultOutcome.MET, at);

        assertThatThrownBy(() -> file(mock(WorkItems.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The research dataset could not resolve its items.");
    }

    /** A reader for an instance that runs a research program, behind the transaction that the reader itself declares. */
    private ResearchDatasetReader reader(ResearchResults results, MentorFigures mentor, WorkItems items) {
        var proxy = new ProxyFactory(new ResearchDatasetReader(
                datasetRows,
                members,
                ResearchConsentTestSupport.forOrganization(context, "AET"),
                results,
                mentor,
                reviews,
                practices,
                items));
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(context.getBean(BeanFactoryTransactionAttributeSourceAdvisor.class));
        return (ResearchDatasetReader) proxy.getProxy();
    }

    private String file(WorkItems items) {
        var from = at.minus(1, ChronoUnit.DAYS);
        var to = at.plus(1, ChronoUnit.DAYS);
        var snapshot = reader(results, mentor, items).read(workspace, from, to);
        var assembled = ResearchDatasetAssembler.assemble(
                snapshot, new UUID(0, 1), from, to, at.plus(30, ChronoUnit.DAYS), 1, SOURCE, keys);
        return new String(mapper.writeValueAsBytes(assembled.dataset()), StandardCharsets.UTF_8);
    }

    private record Shipped(
            String slug,
            PracticeDefinition definition,
            @Nullable FolderWorkflow workflow) {}

    private List<Shipped> shippedForThisWork() {
        return catalog.catalog().practices().stream()
                .filter(entry -> entry.definition().kind().equals(course.item().getKind()))
                .map(entry -> new Shipped(
                        entry.slug(),
                        entry.definition().definition(),
                        entry.definition().workflow()))
                .toList();
    }

    private Practice practice(@Nullable String catalogSlug, PracticeDefinition definition) {
        return practice(catalogSlug, definition, null);
    }

    private Practice practice(
            @Nullable String catalogSlug, PracticeDefinition definition, @Nullable FolderWorkflow workflow) {
        Practice practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "research-" + UUID.randomUUID(),
                course.item().getKind(),
                definition,
                null,
                0,
                course.account().getId(),
                PracticeState.ACTIVE,
                catalogSlug,
                workflow == null
                        ? null
                        : new WorkflowPin(
                                packages.save(workspace, workflow.key(), workflow.files(), null),
                                workflow.practice())));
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
