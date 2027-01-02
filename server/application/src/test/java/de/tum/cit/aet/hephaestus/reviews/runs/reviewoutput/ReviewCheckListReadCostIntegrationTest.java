package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewCheckListReadCostIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewCheckQueryService checks;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private WebTestClient http;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldFilterCheckPagesByTheRecordedKindAndKeepTheTieBreakOrder() {
        var scenario = data.scenario();
        var ws = scenario.workspace().getId();
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(scenario.account().getId()).toString(), new String[0], "check-kind-token"));
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var first = data.operationalCheck(scenario, CheckOutcome.NOT_MET, at);
        var second = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at);
        var newest = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(1));
        data.operationalCheck(data.scenario(), CheckOutcome.NOT_MET, at.plusSeconds(2));
        var tied = Stream.of(first.getId(), second.getId())
                .sorted(Comparator.comparing(UUID::toString).reversed())
                .toList();
        var kind = byKind(scenario.item().getKind().value());
        var page = checks.list(ws, kind, CheckSort.NEWEST, PageRequest.of(0, 2));
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(ReviewCheckDTO::id).containsExactly(newest.getId(), tied.getFirst());
        assertThat(checks.list(ws, kind, CheckSort.NEWEST, PageRequest.of(1, 2)).getContent())
                .extracting(ReviewCheckDTO::id)
                .containsExactly(tied.getLast());
        assertThat(checks.list(ws, byKind("outline.document"), CheckSort.NEWEST, PageRequest.of(0, 2))
                        .getContent())
                .isEmpty();
    }

    private static CheckQueryFilter byKind(String kind) {
        return new CheckQueryFilter(null, null, kind, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void shouldKeepOperatorCheckListReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        var account = Objects.requireNonNull(scenario.account().getId());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                account.toString(), new String[0], "check-read-cost-token"));
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var ids = new ArrayList<UUID>();
        var first = data.operationalCheck(scenario, CheckOutcome.NOT_MET, at);
        ids.add(first.getId());
        var accepted = data.mark(first, CheckMarkKind.ACCEPTED, account);
        ids.add(data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(1))
                .getId());
        var foreign = data.operationalCheck(data.scenario(), CheckOutcome.NOT_MET, at);

        var small = OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> reads.measure(() -> checks.list(
                        scenario.workspace().getId(), CheckQueryFilter.ALL, CheckSort.NEWEST, PageRequest.of(0, 32))));
        assertThat(small.value().getContent()).extracting(ReviewCheckDTO::id).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(small.value().getContent()).allSatisfy(row -> {
            assertThat(row.outcome()).isEqualTo(CheckOutcome.NOT_MET);
            assertThat(row.problemCount()).isEqualTo(1);
        });
        assertThat(small.value().getContent().stream()
                        .filter(row -> row.id().equals(first.getId()))
                        .findFirst()
                        .orElseThrow()
                        .acceptedAt())
                .isEqualTo(accepted.getCreatedAt());
        for (int index = 2; index < 8; index++) {
            ids.add(data.operationalCheck(otherDeveloperWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(index))
                    .getId());
        }

        var larger = OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> reads.measure(() -> checks.list(
                        scenario.workspace().getId(), CheckQueryFilter.ALL, CheckSort.NEWEST, PageRequest.of(0, 32))));

        assertThat(larger.value().getContent())
                .extracting(ReviewCheckDTO::id)
                .containsExactlyInAnyOrderElementsOf(ids)
                .doesNotContain(foreign.getId());
        assertThat(larger.value().getContent()).containsAll(small.value().getContent());
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements());
        // One read per page loads the copied identities of every retained review item.
        assertThat(larger.cost().statements()).isLessThanOrEqualTo(18);
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    @Test
    void shouldKeepOperatorResultRequestCostBoundedAsThePageGrows() {
        var scenario = data.scenario();
        var at = Instant.parse("2026-01-01T00:00:00Z");
        for (int index = 0; index < 2; index++) {
            data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(index));
        }
        var foreign = data.operationalCheck(data.scenario(), CheckOutcome.NOT_MET, at);
        var path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/checks?size=32";
        var small = requests.measure(
                http,
                client -> client.get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(2));
        for (int index = 2; index < 8; index++) {
            data.operationalCheck(otherDeveloperWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(index));
        }

        var larger = requests.measure(
                http,
                client -> client.get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(8)
                        .jsonPath("$.content[?(@.id=='" + foreign.getId() + "')]")
                        .isEmpty());

        assertThat(larger.statements())
                .as("small=%s, larger=%s", small.statements(), larger.statements())
                .isEqualTo(small.statements());
        // One read per page loads the copied identities of every retained review item.
        assertThat(larger.statements()).isLessThanOrEqualTo(23);
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    /**
     * A page of problems reads each of its checks once: their views, evidence permission, marks and developers are
     * read for the whole page, so the statements do not grow with the checks on it.
     */
    @Test
    void shouldKeepOperatorProblemListReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        var account = Objects.requireNonNull(scenario.account().getId());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                account.toString(), new String[0], "problem-read-cost-token"));
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var first = data.operationalCheck(scenario, CheckOutcome.NOT_MET, at);
        var accepted = data.mark(first, CheckMarkKind.ACCEPTED, account);
        data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(1));
        data.operationalCheck(data.scenario(), CheckOutcome.NOT_MET, at);
        var every = new ProblemQueryFilter(null, null, null, false, ReviewListSort.NEWEST);

        var small = OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> reads.measure(() -> checks.listProblems(
                        scenario.workspace().getId(), CheckQueryFilter.ALL, every, PageRequest.of(0, 25))));
        assertThat(small.value().getContent()).hasSize(2);
        assertThat(small.value().getContent())
                .filteredOn(row -> row.checkId().equals(first.getId()))
                .singleElement()
                .satisfies(row -> assertThat(row.acceptedAt()).isEqualTo(accepted.getCreatedAt()));
        for (int index = 2; index < 8; index++) {
            data.operationalCheck(otherDeveloperWork(scenario), CheckOutcome.NOT_MET, at.plusSeconds(index));
        }

        var larger = OrganizationJobs.workspace(scenario.workspace().getId())
                .call(() -> reads.measure(() -> checks.listProblems(
                        scenario.workspace().getId(), CheckQueryFilter.ALL, every, PageRequest.of(0, 25))));

        assertThat(larger.value().getContent()).hasSize(8);
        assertThat(larger.value().getContent()).containsAll(small.value().getContent());
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements());
    }

    private ReviewIntegrationData.Scenario otherDeveloperWork(ReviewIntegrationData.Scenario scenario) {
        var work = data.onOtherWork(scenario);
        return new ReviewIntegrationData.Scenario(
                work.workspace(), data.member(work.workspace().getId()), work.practice(), work.item());
    }
}
