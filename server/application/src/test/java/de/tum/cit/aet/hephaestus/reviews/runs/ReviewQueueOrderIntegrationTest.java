package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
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
    ReviewItemRepository items;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldSelectOnlyTheListedTrialPracticeOfThisWorkspaceAndItem() {
        var current = data.scenario();
        long workspace = current.workspace().getId();
        long item = current.item().getId();
        var pending =
                admissions.pending(current, Instant.now(), current.account().getId(), "current", ReviewOrigin.TRIAL);
        admissions.withheld(pending, "NOT_RUN");
        var trial = pending.review().getId();

        assertThat(items.executablePracticeIds(workspace, trial, item))
                .containsExactly(current.practice().id());
        assertThat(items.executablePracticeIds(data.scenario().workspace().getId(), trial, item))
                .isEmpty();
        assertThat(items.executablePracticeIds(
                        workspace, trial, data.onOtherWork(current).item().getId()))
                .isEmpty();

        var request =
                admissions.pending(current, Instant.now(), current.account().getId());
        assertThat(items.executablePracticeIds(workspace, request.review().getId(), item))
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
}
