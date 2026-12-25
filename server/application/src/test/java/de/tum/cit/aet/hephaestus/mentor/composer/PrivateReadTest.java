package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PrivateReadTest {
    private final JsonMapper mapper = new JsonMapper();
    private final UUID current = UUID.randomUUID();
    private final UUID earlier = UUID.randomUUID();
    private final UUID comment = UUID.randomUUID();
    private final UUID card = UUID.randomUUID();
    private final UUID queued = UUID.randomUUID();

    private Admission admission(String words) {
        return Admission.of(mapper.readTree("""
            {
              "admitted": [{"resultId":"%s","practiceSlug":"tests","outcome":"NOT_MET"}],
              "publicReviewed": true,
              "practicePageSupport": {"state":"COMPLETE","readAt":"2026-10-14T00:00:00Z",
                 "practices":[{"practiceSlug":"tests","decision":"ADMIT","occurrences":[{"resultId":"%s"}]}]},
              "privateHistory": {"coverage":{"hasMore":false,"omittedWithoutCopyAuthority":0},
                "delivered":[{"id":"%s","body":"%s"},{"body":null}],
                "queued":[{"feedbackId":"%s","body":"Try a failure."}]}
            }
            """.formatted(current, earlier, card, words, queued)), Map.of());
    }

    @Test
    void shouldGiveThePageAndConversationOnlyTheirOwnSources() {
        var state = admission("Test the failure.");
        var files = ComposerTurns.workspace(Map.of(), new byte[0], state);
        PrivateFeedback.stageHistory(state, files);
        var page = PrivateRead.of(state, files, FeedbackDestination.PRACTICE_PAGE, comment, mapper);
        var notes = PrivateRead.of(state, files, FeedbackDestination.CONVERSATION, comment, mapper);
        assertThat(page.complete()).isTrue();
        assertThat(notes.complete()).isTrue();
        assertThat(page.feedback()).containsExactlyInAnyOrder(comment, card, queued);
        assertThat(notes.feedback()).isEqualTo(page.feedback());
        assertThat(page.results()).containsExactlyInAnyOrder(current, earlier);
        assertThat(notes.results()).containsExactly(current);
    }

    @Test
    void shouldKeepTheWiderRecordForAMissingOrCutRead() {
        var state = admission("a".repeat(JsonText.BLOCK_LIMIT + 1));
        var files = ComposerTurns.workspace(Map.of(), new byte[0], state);
        assertThat(PrivateRead.of(state, files, FeedbackDestination.PRACTICE_PAGE, comment, mapper)
                        .complete())
                .isFalse();
        PrivateFeedback.stageHistory(state, files);
        var cut = PrivateRead.of(state, files, FeedbackDestination.PRACTICE_PAGE, comment, mapper);
        assertThat(cut.complete()).isFalse();
        assertThat(cut.feedback()).containsExactlyInAnyOrder(comment, queued);
        assertThat(PrivateRead.of(admission("ok"), files, FeedbackDestination.CONVERSATION, null, mapper)
                        .complete())
                .isFalse();
    }
}
