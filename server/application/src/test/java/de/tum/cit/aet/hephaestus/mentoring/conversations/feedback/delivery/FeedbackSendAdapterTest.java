package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.actions.outbox.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackSendAdapterTest {

    /** A removal waits for the resume. Every other send only reads. */
    @ParameterizedTest
    @CsvSource({
        "POST, ADAPTER_DECIDES",
        "EDIT, ADAPTER_DECIDES",
        "READBACK, ADAPTER_DECIDES",
        "RETRACT, WAITS",
    })
    void shouldHoldOnlyARemovalWhileItsWorkspaceIsInactive(FeedbackSendAction action, InactiveWorkspace expected) {
        var adapter = new FeedbackSendAdapter(
                mock(FeedbackSendService.class),
                mock(FeedbackSendTransactions.class),
                mock(FeedbackRepository.class),
                mock(ProductItemQuery.class),
                mock(FeedbackRestoreCheck.class));
        var payload = new JsonMapper().createObjectNode();

        assertThat(adapter.whileInactive("feedback:0198c0de-0000-7000-8000-000000000001:1:" + action.name(), payload))
                .isEqualTo(expected);
    }

    @Test
    void shouldWaitOnlyForTheConnectionThatBroughtTheReviewedWork() {
        var feedback = mock(FeedbackRepository.class);
        var items = mock(ProductItemQuery.class);
        var adapter = new FeedbackSendAdapter(
                mock(FeedbackSendService.class),
                mock(FeedbackSendTransactions.class),
                feedback,
                items,
                mock(FeedbackRestoreCheck.class));
        var held = UUID.randomUUID();
        var free = UUID.randomUUID();
        var onPaused = new ItemRef(7L, 11L, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), 1L);
        var onOther = new ItemRef(7L, 12L, new ItemKind(ItemKind.GITLAB_MERGE_REQUEST), 2L);
        var aboutPaused = mock(Feedback.class);
        var aboutOther = mock(Feedback.class);
        when(aboutPaused.getReviewedItemId()).thenReturn(11L);
        when(aboutOther.getReviewedItemId()).thenReturn(12L);
        when(feedback.findByIdAndWorkspaceId(held, 7L)).thenReturn(Optional.of(aboutPaused));
        when(feedback.findByIdAndWorkspaceId(free, 7L)).thenReturn(Optional.of(aboutOther));
        when(items.findAlsoRemoved(7L, 11L)).thenReturn(Optional.of(onPaused));
        when(items.findAlsoRemoved(7L, 12L)).thenReturn(Optional.of(onOther));
        when(items.toolPaused(onPaused)).thenReturn(true);

        assertThat(adapter.toolPaused(7L, payload(held))).isTrue();
        assertThat(adapter.toolPaused(7L, payload(free))).isFalse();
    }

    private static JsonNode payload(UUID feedback) {
        return new JsonMapper().createObjectNode().put("feedbackId", feedback.toString());
    }
}
