package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Which copies prove an earlier write that ended uncertain, when the provider never took some of them. */
@Tag("unit")
class PriorWritesTest {
    private static final long WORKSPACE = 7;
    private static final UUID WRITE = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee");
    private static final String KEY = key('a');
    private static final String LATER_KEY = key('b');

    private final AgentActions actions = mock(AgentActions.class);

    @Test
    void shouldSettleTheWriteWhoseKeyANeverTakenCopyCarries() {
        when(actions.deliveryKey(WORKSPACE, WRITE)).thenReturn(Optional.of(KEY));

        assertThat(resolve(neverTaken(marker(KEY)))).isTrue();

        verify(actions).resolveUncertainty(WORKSPACE, WRITE, UncertaintyResolution.ABSENT);
    }

    /** A retry gave the copy the key of its own write, so it says nothing about the earlier one. */
    @Test
    void shouldNotSettleTheWriteWithANeverTakenCopyOfAnotherWrite() {
        when(actions.deliveryKey(WORKSPACE, WRITE)).thenReturn(Optional.of(KEY));

        resolve(neverTaken(marker(LATER_KEY)));

        assertUnsettled();
    }

    @Test
    void shouldHoldTheWriteWhileAnotherCopyIsUnknown() {
        when(actions.deliveryKey(WORKSPACE, WRITE)).thenReturn(Optional.of(KEY));

        assertThat(resolve(neverTaken(marker(KEY)), started(marker(LATER_KEY)))).isFalse();

        assertUnsettled();
    }

    /** Copies from before delivery keys carry none, so all of them count for the write. */
    @Test
    void shouldSettleAWriteFromBeforeTheKeysOnlyOnceEachOfItsCopiesIsKnown() {
        when(actions.deliveryKey(WORKSPACE, WRITE)).thenReturn(Optional.empty());
        var neverTaken = neverTaken("<!-- released-feedback-marker -->");

        assertThat(resolve(neverTaken, started("<!-- released-feedback-marker -->")))
                .isFalse();
        assertUnsettled();

        assertThat(resolve(neverTaken)).isTrue();
        verify(actions).resolveUncertainty(WORKSPACE, WRITE, UncertaintyResolution.ABSENT);
    }

    private boolean resolve(FeedbackCopy... copies) {
        return PriorWrites.resolve(actions, WORKSPACE, WRITE, List.of(copies));
    }

    private void assertUnsettled() {
        verify(actions, never()).resolveUncertainty(anyLong(), any(), any());
    }

    private static FeedbackCopy neverTaken(String marker) {
        return FeedbackCopy.builder()
                .kind(FeedbackCopyKind.SUMMARY)
                .state(FeedbackCopyState.FAILED)
                .writeMarker(marker)
                .readback(FeedbackCopyReadback.ABSENT)
                .build();
    }

    private static FeedbackCopy started(String marker) {
        return FeedbackCopy.builder()
                .kind(FeedbackCopyKind.SUMMARY)
                .state(FeedbackCopyState.WRITE_STARTED)
                .writeStartedAt(Instant.EPOCH)
                .writeMarker(marker)
                .readback(FeedbackCopyReadback.UNKNOWN)
                .build();
    }

    private static String key(char digit) {
        return "work:v1:" + String.valueOf(digit).repeat(40);
    }

    private static String marker(String key) {
        return "<!-- hephaestus:v1 lane=" + "c".repeat(40) + " gen=1 key=" + key + " part=summary -->";
    }
}
