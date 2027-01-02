package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.LaneAction;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class FeedbackCopyCleanupCustodyTest {
    private static final long WORKSPACE = 7;
    private static final UUID FEEDBACK = UUID.fromString("0198c0de-0000-7000-8000-000000000001");
    private static final UUID COPY = UUID.fromString("0198c0de-0000-7000-8000-000000000003");
    private static final UUID SEND = UUID.fromString("0198c0de-0000-7000-8000-000000000002");
    private static final String PULL = "https://github.com/octo-org/service/pull/5";

    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final AgentActions actions = mock(AgentActions.class);
    private final WorkItems work = mock(WorkItems.class);
    private final RegisteredItemLabels labels = mock(RegisteredItemLabels.class);
    private final FeedbackCopyCleanupCustody custody = new FeedbackCopyCleanupCustody(
            feedback,
            mock(FeedbackCopyRepository.class),
            actions,
            new SendPlaces(work, labels, mock(OwnerScope.class)),
            Optional.empty());

    @ParameterizedTest
    @CsvSource({"POST, UNCERTAIN", "EDIT, UNCERTAIN", "POST, FAILED"})
    void shouldLinkTheWorkOfACopyWhoseReadbackEndedWithoutAnAnswer(String action, ActionState state) {
        newest(SEND + ":" + action, state);
        onTheWork();

        assertThat(custody.unansweredWork(WORKSPACE, List.of(FEEDBACK))).isEqualTo(Map.of(FEEDBACK, PULL));
        assertThat(FeedbackCopyCleanupCustody.unansweredLocator(COPY, PULL))
                .isEqualTo("feedback-copy:" + COPY + "?on=" + PULL);
        assertThat(FeedbackCopyCleanupCustody.unansweredLocator(COPY, "")).isEqualTo("feedback-copy:" + COPY);
    }

    /** Only the end of a readback is an answer that nobody got. A first write, a removal and a repair prove nothing. */
    @ParameterizedTest
    @CsvSource({
        "0198c0de-0000-7000-8000-000000000002:POST, EXECUTING",
        "0198c0de-0000-7000-8000-000000000002:POST, ADMITTED",
        "0198c0de-0000-7000-8000-000000000002:POST, DONE",
        "0198c0de-0000-7000-8000-000000000002:POST, CANCELLED",
        "0198c0de-0000-7000-8000-000000000002:RETRACT, UNCERTAIN",
        "0198c0de-0000-7000-8000-000000000002:READBACK, UNCERTAIN",
        "3:POST, UNCERTAIN",
        "shared:7:3:github:5:w2:POST, UNCERTAIN",
        "shared:7:3:github:5:w2:EDIT, UNCERTAIN",
    })
    void shouldKeepWaitingForEveryOtherSend(String key, ActionState state) {
        newest(key, state);

        assertThat(custody.unansweredWork(WORKSPACE, List.of(FEEDBACK))).isEmpty();
        verifyNoInteractions(feedback);
    }

    private void newest(String key, ActionState state) {
        var now = Instant.parse("2026-12-23T12:00:00Z");
        String prefix = "feedback:" + FEEDBACK + ":";
        when(actions.newestWithKeyPrefix(WORKSPACE, prefix))
                .thenReturn(Optional.of(new LaneAction(
                        SEND,
                        FeedbackSendAdapter.KIND,
                        prefix + key,
                        state,
                        8,
                        false,
                        now,
                        state == ActionState.UNCERTAIN ? ActionStopReason.WRITE_UNCONFIRMED : null,
                        null,
                        now,
                        now,
                        Wanted.PRESENT,
                        false,
                        false,
                        null)));
    }

    private void onTheWork() {
        var row = mock(Feedback.class);
        when(row.getId()).thenReturn(FEEDBACK);
        when(row.getItemId()).thenReturn(5L);
        when(feedback.findByWorkspaceIdAndIdIn(anyLong(), any())).thenReturn(List.of(row));
        when(work.items(WORKSPACE, Set.of(5L)))
                .thenReturn(List.of(new WorkItems.Stored(5, ItemKind.GITHUB_PULL_REQUEST, null, 27L, 3L, null)));
        when(labels.labels(
                        WORKSPACE, List.of(new ItemRef(WORKSPACE, 5, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), 27L))))
                .thenReturn(Map.of(
                        5L,
                        new ItemLabel(
                                5,
                                "#5",
                                "Retry the call",
                                "pull request",
                                5,
                                "octo-org/service",
                                PULL,
                                IntegrationKind.GITHUB)));
    }
}
