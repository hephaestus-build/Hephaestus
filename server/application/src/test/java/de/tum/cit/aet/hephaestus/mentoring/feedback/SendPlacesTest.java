package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.actions.declared.ActionOutcome;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions.ProposedAction;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What an administrator reads about a comment that the erasure of a person leaves in the tool. */
class SendPlacesTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final String URL = "https://github.com/a/b/pull/7";

    private final DeclaredActions actions = mock(DeclaredActions.class);
    private final WorkItems work = mock(WorkItems.class);
    private final RegisteredItemLabels labels = mock(RegisteredItemLabels.class);
    private final SendPlaces places = new SendPlaces(actions, work, labels);

    @Test
    void shouldLinkTheWorkOfACommentThatIsThere() {
        ended(ActionOutcome.CONFIRMED);
        onGitHub();

        assertThat(places.of(WS, ITEM, "w1")).contains(new ExternalDelivery(WS, URL));
    }

    @Test
    void shouldNameTheCommentWhenTheWorkHasNoAddressAnyMore() {
        ended(ActionOutcome.CONFIRMED);

        assertThat(places.of(WS, ITEM, "w1")).contains(new ExternalDelivery(WS, "GITHUB IC_1"));
    }

    @ParameterizedTest
    @EnumSource(
            value = ActionOutcome.class,
            names = {"PENDING", "UNCERTAIN"})
    void shouldSayThatACommentMayBeThereWhileNobodyKnows(ActionOutcome outcome) {
        ended(outcome);
        onGitHub();

        assertThat(places.of(WS, ITEM, "w1")).contains(new ExternalDelivery(WS, "feedback-copy:w1?on=" + URL));
    }

    @ParameterizedTest
    @EnumSource(
            value = ActionOutcome.class,
            names = {"FAILED", "NOT_ATTEMPTED", "REMOVED", "UNDONE"})
    void shouldListNothingWhenTheToolHasNothing(ActionOutcome outcome) {
        ended(outcome);

        assertThat(places.of(WS, ITEM, "w1")).isEmpty();
    }

    private void ended(ActionOutcome outcome) {
        when(actions.find(WS, "w1"))
                .thenReturn(Optional.of(new ProposedAction(
                        "w1",
                        "GITHUB",
                        "COMMENT",
                        8,
                        "scm.pull_request",
                        "1#7",
                        outcome,
                        "IC_1",
                        null,
                        Instant.EPOCH,
                        null)));
    }

    private void onGitHub() {
        lenient()
                .when(work.items(WS, Set.of(ITEM)))
                .thenReturn(List.of(new WorkItems.Stored(ITEM, "scm.pull_request", 5L, null, null, 8L, "GITHUB")));
        lenient()
                .when(labels.labels(eq(WS), any()))
                .thenReturn(Map.of(ITEM, new ItemLabel(ITEM, "#7", "Upload", "pull request", 7, "a/b", URL, null)));
    }
}
