package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.result.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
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

class ReviewResultListReadCostIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewResultQueryService results;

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
    void shouldFilterResultPagesByTheRecordedKindAndKeepTheTieBreakOrder() {
        var scenario = data.scenario();
        var ws = scenario.workspace().getId();
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(scenario.account().getId()).toString(), new String[0], "result-kind-token"));
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var first = data.operationalResult(scenario, ResultOutcome.NOT_MET, at);
        var second = data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, at);
        var newest = data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(1));
        data.operationalResult(data.scenario(), ResultOutcome.NOT_MET, at.plusSeconds(2));
        var tied = Stream.of(first.getId(), second.getId())
                .sorted(Comparator.comparing(UUID::toString).reversed())
                .toList();
        var kind = byKind(scenario.item().getKind().value());
        var page = results.list(ws, kind, ResultSort.NEWEST, PageRequest.of(0, 2));
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(ReviewResultDTO::id).containsExactly(newest.getId(), tied.getFirst());
        assertThat(results.list(ws, kind, ResultSort.NEWEST, PageRequest.of(1, 2))
                        .getContent())
                .extracting(ReviewResultDTO::id)
                .containsExactly(tied.getLast());
        assertThat(results.list(ws, byKind("scm.file"), ResultSort.NEWEST, PageRequest.of(0, 2))
                        .getContent())
                .isEmpty();
    }

    private static ResultQueryFilter byKind(String kind) {
        return new ResultQueryFilter(null, null, kind, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void shouldKeepOperatorResultListReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        var account = Objects.requireNonNull(scenario.account().getId());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                account.toString(), new String[0], "result-read-cost-token"));
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var ids = new ArrayList<UUID>();
        var first = data.operationalResult(scenario, ResultOutcome.NOT_MET, at);
        ids.add(first.getId());
        var accepted = data.mark(first, ResultMarkKind.ACCEPTED, account);
        ids.add(data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(1))
                .getId());
        var foreign = data.operationalResult(data.scenario(), ResultOutcome.NOT_MET, at);

        var small = reads.measure(() -> results.list(
                scenario.workspace().getId(), ResultQueryFilter.ALL, ResultSort.NEWEST, PageRequest.of(0, 32)));
        assertThat(small.value().getContent()).extracting(ReviewResultDTO::id).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(small.value().getContent()).allSatisfy(row -> {
            assertThat(row.outcome()).isEqualTo(ResultOutcome.NOT_MET);
            assertThat(row.problemCount()).isEqualTo(1);
        });
        assertThat(small.value().getContent().stream()
                        .filter(row -> row.id().equals(first.getId()))
                        .findFirst()
                        .orElseThrow()
                        .acceptedAt())
                .isEqualTo(accepted.getCreatedAt());
        for (int index = 2; index < 8; index++) {
            ids.add(data.operationalResult(otherDeveloperWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(index))
                    .getId());
        }

        var larger = reads.measure(() -> results.list(
                scenario.workspace().getId(), ResultQueryFilter.ALL, ResultSort.NEWEST, PageRequest.of(0, 32)));

        assertThat(larger.value().getContent())
                .extracting(ReviewResultDTO::id)
                .containsExactlyInAnyOrderElementsOf(ids)
                .doesNotContain(foreign.getId());
        assertThat(larger.value().getContent()).containsAll(small.value().getContent());
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements());
        // One read per page loads the copied identities of every retained review item.
        assertThat(larger.cost().statements()).isLessThanOrEqualTo(18);
        assertThat(larger.sql()).noneMatch(sql -> sql.contains("team_snapshot"));
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    @Test
    void shouldKeepOperatorResultRequestCostBoundedAsThePageGrows() {
        var scenario = data.scenario();
        var at = Instant.parse("2026-01-01T00:00:00Z");
        for (int index = 0; index < 2; index++) {
            data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(index));
        }
        var foreign = data.operationalResult(data.scenario(), ResultOutcome.NOT_MET, at);
        var path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/results?size=32";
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
            data.operationalResult(otherDeveloperWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(index));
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
     * A page of problems reads each of its results once: their views, evidence permission, marks and developers are
     * read for the whole page, so the statements do not grow with the results on it.
     */
    @Test
    void shouldKeepOperatorProblemListReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        var account = Objects.requireNonNull(scenario.account().getId());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                account.toString(), new String[0], "problem-read-cost-token"));
        var at = Instant.parse("2026-01-01T00:00:00Z");
        var first = data.operationalResult(scenario, ResultOutcome.NOT_MET, at);
        var accepted = data.mark(first, ResultMarkKind.ACCEPTED, account);
        data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(1));
        data.operationalResult(data.scenario(), ResultOutcome.NOT_MET, at);
        var every = new ProblemQueryFilter(null, null, null, false, ReviewListSort.NEWEST);

        var small = reads.measure(() -> results.listProblems(
                scenario.workspace().getId(), ResultQueryFilter.ALL, every, PageRequest.of(0, 25)));
        assertThat(small.value().getContent()).hasSize(2);
        assertThat(small.value().getContent())
                .filteredOn(row -> row.resultId().equals(first.getId()))
                .singleElement()
                .satisfies(row -> assertThat(row.acceptedAt()).isEqualTo(accepted.getCreatedAt()));
        for (int index = 2; index < 8; index++) {
            data.operationalResult(otherDeveloperWork(scenario), ResultOutcome.NOT_MET, at.plusSeconds(index));
        }

        var larger = reads.measure(() -> results.listProblems(
                scenario.workspace().getId(), ResultQueryFilter.ALL, every, PageRequest.of(0, 25)));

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
