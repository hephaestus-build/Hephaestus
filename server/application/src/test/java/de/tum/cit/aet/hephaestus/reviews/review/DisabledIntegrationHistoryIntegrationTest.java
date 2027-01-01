package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractSlackAndOutlineOffIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class DisabledIntegrationHistoryIntegrationTest extends AbstractSlackAndOutlineOffIntegrationTest
        implements ServiceWorkspace {
    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemRepository storedItems;

    @Autowired
    PracticeRepository practices;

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

    @Override
    public long serviceWorkspaceId() {
        return scenario.workspace().getId();
    }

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
            var check = data.check(history(ref), CheckOutcome.MET, Instant.now().minusSeconds(60));
            get("/practices/reviews/" + check.getReviewId())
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
                "/practices/checks")) {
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
        var check = data.check(history(ref), CheckOutcome.MET, at);
        assertThat(timing.timelines(ref.workspaceId(), List.of(check.getReviewId()))
                        .getFirst()
                        .mergedAt())
                .isNull();
        assertThat(timing.facts(ref.workspaceId(), List.of(check.getReviewId()), at.minusSeconds(1), at.plusSeconds(1))
                        .finishedAfterMerge())
                .isEmpty();
        get("/practices/reviews/timing?allTime=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedAfterMerge")
                .isEqualTo(0);
        merged(ref, at.minusSeconds(30));
        assertThat(timing.timelines(ref.workspaceId(), List.of(check.getReviewId()))
                        .getFirst()
                        .mergedAt())
                .isEqualTo(at.minusSeconds(30));
        assertThat(timing.facts(ref.workspaceId(), List.of(check.getReviewId()), at.minusSeconds(1), at.plusSeconds(1))
                        .finishedAfterMerge())
                .containsExactly(check.getReviewId());
    }

    private void merged(ItemRef ref, @Nullable Instant at) {
        long work = StoredWorkFixtures.mirrorId(jdbc, ref.workspaceId(), ref.itemId());
        String table = StoredWorkFixtures.workTable(jdbc, work);
        fixtureRows.update(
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
        data.check(history(ref), CheckOutcome.MET, at);
        // The scenario's pull request item has no pull request row, so it has no merge facts.
        data.check(scenario, CheckOutcome.MET, at);

        // One such review: the count is withheld, where a failed read of the merge facts would count zero.
        get("/practices/reviews/timing?allTime=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedAfterMerge")
                .isEmpty();
    }

    private ItemRef historyItem(ItemKind kind, long nativeId) {
        var item = data.onOtherWork(scenario, kind, nativeId).item();
        return new ItemRef(item.getWorkspaceId(), item.getId(), item.getKind(), item.getActingConnectionId());
    }

    private Scenario history(ItemRef ref) {
        var connected = scenario.item().getKind();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "history-" + ref.itemId(),
                PracticeKind.of(connected),
                DefinitionTestFixtures.definition(connected, "Describe the work", "Explain the purpose.", null),
                null,
                0,
                scenario.account().getId()));
        long practiceId = practice.getId();
        // No new practice can read a disabled integration. This one is older than the switch.
        // The database refuses to change the kind of a stored practice, so write the old row without that trigger.
        var owner = PostgreSQLTestContainer.ownerJdbc();
        new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                .executeWithoutResult(status -> {
                    owner.execute("SET LOCAL session_replication_role = replica");
                    assertThat(owner.update(
                                    "UPDATE practice SET kind = ? WHERE id = ?",
                                    ref.kind().value(),
                                    practiceId))
                            .isOne();
                });
        practice = practices.findById(practiceId).orElseThrow();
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
