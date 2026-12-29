package de.tum.cit.aet.hephaestus.reviews.review.admission;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AuthoredEvidenceTest extends BaseUnitTest {
    private static final String THREAD = "context/conversation_thread.json";
    private static final String BODY = """
            {"title":"Before","messages":[
              {"authorName":"Ada","text":"I agree."},
              {"authorName":" ","authorLogin":"lin","text":"I agree."}
            ],"summary":"After"}
            """;
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void theOffsetDistinguishesWritersWhoUsedTheSameWords() {
        var quoted = citation(THREAD, THREAD);
        var first = AuthoredEvidence.writer(mapper, BODY, THREAD, "/messages/\\d+", quoted, BODY.indexOf("I agree."));
        var second =
                AuthoredEvidence.writer(mapper, BODY, THREAD, "/messages/\\d+", quoted, BODY.lastIndexOf("I agree."));

        assertThat(AuthoredEvidence.field(first, "authorName", "authorLogin")).isEqualTo("Ada");
        assertThat(AuthoredEvidence.field(second, "authorName", "authorLogin")).isEqualTo("lin");
        assertThat(AuthoredEvidence.field(second, "accountId")).isNull();
    }

    @Test
    void textOutsideTheMessagesBelongsToNeitherWriter() {
        var quoted = citation(THREAD, THREAD);
        for (String text : new String[] {"Before", "After"}) {
            var writer = AuthoredEvidence.writer(mapper, BODY, THREAD, "/messages/\\d+", quoted, BODY.indexOf(text));
            assertThat(AuthoredEvidence.field(writer, "authorName")).isNull();
        }
    }

    @Test
    void anExtractedMessageUsesItsRecordPointerInsteadOfTheOffsetInTheExtract() {
        var quoted = citation(THREAD, THREAD + "#/messages/1/text");
        var writer = AuthoredEvidence.writer(mapper, BODY, THREAD, "/messages/\\d+", quoted, 0);
        assertThat(AuthoredEvidence.field(writer, "authorLogin")).isEqualTo("lin");
    }

    @Test
    void aPointerCannotAttributeAnotherSourceOrAnotherKindOfRecord() {
        var path = THREAD + "#/messages/0/text";
        assertThat(AuthoredEvidence.writer(mapper, BODY, THREAD, "/messages/\\d+", citation("other.json", path), 0))
                .isNull();
        assertThat(AuthoredEvidence.writer(
                        mapper, BODY, THREAD, "/messages/\\d+", citation(THREAD, "other.json#/messages/0/text"), 0))
                .isNull();
        assertThat(AuthoredEvidence.writer(
                        mapper, BODY, THREAD, "/messages/\\d+", citation(THREAD, THREAD + "#/summary"), 0))
                .isNull();
    }

    private static EvidenceCitation citation(String source, String path) {
        return new EvidenceCitation(
                new SourceKind("slack.conversation.thread"), source, path, null, null, 1, 1, "I agree.", null, null);
    }
}
