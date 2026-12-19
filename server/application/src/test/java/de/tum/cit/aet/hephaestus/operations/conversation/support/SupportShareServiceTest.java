package de.tum.cit.aet.hephaestus.operations.conversation.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SupportShareServiceTest {
    @Test
    void shouldMatchTheStoredDigestForMessagesInLedgerOrderWithUtf8ByteLengths() {
        var question = new SupportShareMessageDTO(
                new UUID(0, 2), SupportShareMessageDTO.Author.QUESTION, "Why?\n", Instant.EPOCH);
        var answer =
                new SupportShareMessageDTO(new UUID(0, 1), SupportShareMessageDTO.Author.ANSWER, "ü:✓", Instant.EPOCH);

        assertThat(SupportShareService.digest(List.of(question, answer)))
                .isEqualTo("5376b5bad60891a15e9bd3cf54d5b700223c5b1f7548c0243789a21c30768d59");
    }
}
