package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@TestPropertySource(
        properties = {"hephaestus.integration.slack.enabled=false", "hephaestus.integration.outline.enabled=false"})
class DisabledIntegrationHistoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemIndexService index;

    @Autowired
    ItemRepository storedItems;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ProductReferenceQuery references;

    @Autowired
    ProductItemQuery items;

    @Autowired
    ReviewTimingFactsQuery timing;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Test
    void shouldReadMixedHistoryWithoutEnablingNewCaptureForDisabledIntegrations() {
        var github = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        var thread = historyItem(ThreadEvents.THREAD, 101);
        var document = historyItem(DocumentEvents.DOCUMENT, 102);
        var refs = List.of(github, thread, document);
        for (var ref : refs) {
            var result =
                    data.result(history(ref), ResultOutcome.MET, Instant.now().minusSeconds(60));
            get("/practices/reviews/" + result.getReviewId())
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.item.id")
                    .isEqualTo(Long.toString(ref.itemId()));
        }
        var named = references.items(
                scenario.workspace().getId(), refs.stream().map(ItemRef::itemId).toList());
        assertThat(named).containsOnlyKeys(refs.stream().map(ItemRef::itemId).toArray(Long[]::new));
        for (var ref : refs)
            assertThat(Objects.requireNonNull(named.get(ref.itemId())).reference())
                    .isEqualTo(ProviderReference.UNAVAILABLE);
        for (var ref : List.of(thread, document)) {
            assertThatThrownBy(() -> items.pin(ref, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("The item has no unambiguous source.");
        }
        for (var route : List.of(
                "/practice-groups/standings",
                "/practices/standings",
                "/practice-profile/overview",
                "/practices/reviews",
                "/practices/results")) {
            get(route).expectStatus().isOk().expectBody();
        }
        var foreign = data.scenario();
        assertThat(references.items(
                        foreign.workspace().getId(),
                        refs.stream().map(ItemRef::itemId).toList()))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepMergeTimeUnknownWhenAMergedPullRequestHasNoTimestamp(IdentityProviderType provider) {
        var ref = lookup.work(scenario.workspace(), provider, true);
        merged(ref, null);
        var at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        var result = data.result(history(ref), ResultOutcome.MET, at);
        assertThat(timing.timelines(ref.workspaceId(), List.of(result.getReviewId()))
                        .getFirst()
                        .mergedAt())
                .isNull();
        assertThat(timing.facts(ref.workspaceId(), List.of(result.getReviewId()), at.minusSeconds(1), at.plusSeconds(1))
                        .finishedAfterMerge())
                .isEmpty();
        get("/practices/reviews/timing?allTime=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedAfterMerge")
                .isEqualTo(0);
        merged(ref, at.minusSeconds(30));
        assertThat(timing.timelines(ref.workspaceId(), List.of(result.getReviewId()))
                        .getFirst()
                        .mergedAt())
                .isEqualTo(at.minusSeconds(30));
        assertThat(timing.facts(ref.workspaceId(), List.of(result.getReviewId()), at.minusSeconds(1), at.plusSeconds(1))
                        .finishedAfterMerge())
                .containsExactly(result.getReviewId());
    }

    private void merged(ItemRef ref, @Nullable Instant at) {
        long work = Objects.requireNonNull(ref.sourceId());
        String table = StoredWorkFixtures.workTable(jdbc, work);
        jdbc.update(
                "UPDATE " + table + " SET " + (table.startsWith("github.") ? "merged = true" : "state = 'merged'")
                        + ", merged_at = ? WHERE id = ?",
                at == null ? null : at.atOffset(ZoneOffset.UTC),
                work);
    }

    /** Work without merge facts keeps an unknown merge time, and the timing route still measures the other work. */
    @Test
    void shouldMeasureTheTimingOfMergedWorkWhenOtherWorkHasNoMergeFacts() {
        var at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        var ref = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        merged(ref, at.minusSeconds(30));
        data.result(history(ref), ResultOutcome.MET, at);
        // The scenario's pull request item has no pull request row, so it has no merge facts.
        data.result(scenario, ResultOutcome.MET, at);

        // One such review: the count is withheld, where a failed read of the merge facts would count zero.
        get("/practices/reviews/timing?allTime=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedAfterMerge")
                .isEmpty();
    }

    private ItemRef historyItem(ItemKind kind, long sourceId) {
        return index.upsert(new ItemRegistration(scenario.workspace().getId(), kind, sourceId, null));
    }

    private Scenario history(ItemRef ref) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "history-" + ref.itemId(),
                ref.kind(),
                DefinitionTestFixtures.definition(ref.kind(), "Describe the work", "Explain the purpose.", null),
                null,
                0,
                scenario.account().getId()));
        var item = storedItems
                .findByIdAndWorkspaceId(ref.itemId(), ref.workspaceId())
                .orElseThrow();
        return new Scenario(scenario.workspace(), scenario.account(), practice, item);
    }

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }
}
