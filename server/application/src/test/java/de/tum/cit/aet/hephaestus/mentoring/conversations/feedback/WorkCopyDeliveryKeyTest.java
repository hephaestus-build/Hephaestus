package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class WorkCopyDeliveryKeyTest {
    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    void derivesTheKeyFromSourceFactsInCanonicalOrder() {
        var source = new WorkCopyDelivery(7, "github:123#31", 42);

        assertThat(source.lane()).isEqualTo("48107c69fc32cf4312624f3d8ae2f42b93f34830");
        assertThat(source.key(FeedbackSendAction.POST, List.of(SECOND, FIRST), 12))
                .isEqualTo("work:v1:a55c5f47c802e96faa6c702b68bd009c5d947cb6")
                .isEqualTo(source.key(FeedbackSendAction.POST, List.of(FIRST, SECOND, FIRST), 12));
        assertThat(source.key(FeedbackSendAction.EDIT, List.of(FIRST, SECOND), 12))
                .isEqualTo("work:v1:1b9e27b3c187b436d59355166a170f11e35b70de");
        assertThat(source.key(FeedbackSendAction.POST, List.of(FIRST, SECOND), 13))
                .isNotEqualTo(source.key(FeedbackSendAction.POST, List.of(FIRST, SECOND), 12));
        assertThat(new WorkCopyDelivery(8, "github:123#31", 42).lane()).isNotEqualTo(source.lane());
    }
}
