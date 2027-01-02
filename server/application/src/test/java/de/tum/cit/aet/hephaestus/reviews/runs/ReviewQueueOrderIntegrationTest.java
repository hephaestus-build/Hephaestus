package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PracticeKinds;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ReviewQueueOrderIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewItemRepository items;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldStartWithoutACurrentResultThenByOldestLastVerdictWithinTheWorkspace() {
        var current = data.scenario();
        var old = anotherPractice(current, "old");
        var recent = anotherPractice(current, "recent");
        var missing = anotherPractice(current, "missing");
        var now = Instant.now();
        data.check(current, CheckOutcome.MET, now.minusSeconds(172800), now.minusSeconds(172800), "current");
        data.check(old, CheckOutcome.MET, now.minusSeconds(86400), now.minusSeconds(86400), "previous");
        data.check(recent, CheckOutcome.MET, now.minusSeconds(3600), now.minusSeconds(3600), "previous");
        var pending = admissions.pending(current, now, current.account().getId(), "current");
        admissions.assigned(pending, old.practice());
        admissions.assigned(pending, recent.practice());
        admissions.assigned(pending, missing.practice());

        assertThat(items.executablePracticeIds(
                        current.workspace().getId(),
                        pending.review().getId(),
                        current.item().getId()))
                .containsExactly(
                        missing.practice().getId(),
                        old.practice().getId(),
                        recent.practice().getId(),
                        current.practice().getId());
        var other = data.scenario();
        assertThat(items.executablePracticeIds(
                        other.workspace().getId(),
                        pending.review().getId(),
                        current.item().getId()))
                .isEmpty();
    }

    @Test
    @UnboundEntryPoint
    void shouldGiveEachOrganizationItsOwnBatchWhileTheOlderQueueStillHasWork(
            @Autowired ReviewOccasionRepository queue, @Autowired ReviewRequestTransactions transactions) {
        var first = fixtureSql.first();
        var host = "course-" + UUID.randomUUID() + ".example.test";
        long id = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "INSERT INTO organization(host,name) VALUES (?, 'Course') RETURNING id", Long.class, host));
        var second = new OrganizationContext(id, host, false);
        var now = Instant.now();
        var older = first.bind().call(() -> enqueue(queue, transactions, now.minusSeconds(60), 5));
        var newer = second.bind().call(() -> enqueue(queue, transactions, now.minusSeconds(10), 3));

        // The first queue alone would fill both turns if the limit came before the organization.
        assertThat(first.bind().call(() -> take(queue, transactions, now)))
                .containsExactlyElementsOf(older.subList(0, 2));
        assertThat(second.bind().call(() -> take(queue, transactions, now)))
                .containsExactlyElementsOf(newer.subList(0, 2));
        assertThat(first.bind().call(() -> take(queue, transactions, now)))
                .containsExactlyElementsOf(older.subList(2, 4));
        assertThat(second.bind().call(() -> take(queue, transactions, now))).containsExactly(newer.getLast());
    }

    private List<UUID> enqueue(
            ReviewOccasionRepository queue, ReviewRequestTransactions transactions, Instant start, int count) {
        var work = data.scenario();
        long workspace = work.workspace().getId();
        var ids = Stream.generate(UUID::randomUUID).limit(count).toList();
        return OrganizationJobs.workspace(workspace)
                .call(() -> transactions.writeOfWorkspace(workspace, () -> {
                    int offset = 0;
                    for (var event : ids) {
                        var at = start.plusSeconds(offset++);
                        var fact = new ItemEventView(
                                work.item().getId(),
                                work.item().getKind(),
                                EventType.OPENED,
                                event.toString(),
                                null,
                                at);
                        assertThat(queue.record(workspace, event, fact, at)).isOne();
                    }
                    return ids;
                }));
    }

    private static List<UUID> take(
            ReviewOccasionRepository queue, ReviewRequestTransactions transactions, Instant now) {
        var due = queue.claimDue(now, Instant.EPOCH, Instant.EPOCH, true, 2, 0);
        for (var event : due) {
            var workspace = event.getWorkspaceId();
            int claimed = OrganizationJobs.workspace(workspace)
                    .call(() -> transactions.writeOfWorkspace(
                            workspace,
                            () -> queue.claim(
                                    workspace, event.getItemId(), event.getId(), UUID.randomUUID(), now, true)));
            assertThat(claimed).isOne();
        }
        return due.stream().map(ReviewOccasionRepository.DueEvent::getId).toList();
    }

    private Scenario anotherPractice(Scenario scenario, String slug) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                PracticeKinds.of(scenario.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        return new Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
    }
}
