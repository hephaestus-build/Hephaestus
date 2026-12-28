package de.tum.cit.aet.hephaestus.mentor.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class HomeFeedbackReadCostIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    HomeReads home;

    @Autowired
    ReviewIntegrationData reviews;

    @Autowired
    PracticeModelTestFixtures pieces;

    @Autowired
    SqlStatementCounter sql;

    @MockitoBean
    ResultVisibilityPolicy visibility;

    @Test
    void shouldPageFiveHundredFeedbackAcrossTwentyWorkspacesWithinTheStatementBudget() {
        when(visibility.asOneRead(anyLong(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(visibility.permitsShown(anyLong(), anyCollection(), any()))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));
        var kind = new ItemKind("docs.document");
        var definition = DefinitionTestFixtures.definition(kind, "Explain the change", "Name why it changed.", null);
        var own = reviews.scenario(kind, definition);
        long person = Objects.requireNonNull(own.account().getId());
        var at = Instant.now().minusSeconds(1_000);
        for (int workspace = 0; workspace < 20; workspace++) {
            var scenario = workspace == 0 ? own : reviews.scenario(kind, definition);
            if (workspace != 0)
                workspaceMembershipService.createMembership(scenario.workspace(), person, WorkspaceRole.MEMBER);
            var scoped = new ReviewIntegrationData.Scenario(
                    scenario.workspace(), own.account(), scenario.practice(), scenario.item());
            for (int card = 0; card < 25; card++) {
                var work = reviews.onOtherWork(scoped);
                var time = at.plusSeconds(workspace * 25L + card);
                var result = reviews.result(work, ResultOutcome.NOT_MET, time);
                pieces.feedback(
                        result, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Name what changed.", time);
            }
        }

        var first = sql.measure(() -> home.feedback(person, null, 1_000));
        assertThat(first.value().unavailable()).isEmpty();
        assertThat(first.value().page().content()).hasSize(100);
        assertThat(first.statements()).isLessThanOrEqualTo(580);
        var cursor = Objects.requireNonNull(first.value().page().nextCursor());
        var second = sql.measure(() -> home.feedback(person, cursor, 100));
        assertThat(second.value().page().content())
                .hasSize(100)
                .doesNotContainAnyElementsOf(first.value().page().content());
        assertThat(second.statements()).isLessThanOrEqualTo(580);

        var activity = sql.measure(() -> home.activity(person));
        assertThat(activity.value().hasNew()).isTrue();
        assertThat(activity.value().unavailable()).isEmpty();
        assertThat(activity.sql()).anyMatch(statement -> statement.contains("f.seen_at IS NULL"));
        assertThat(activity.statements()).isLessThanOrEqualTo(50);
    }
}
