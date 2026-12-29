package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Writes feedback from the results a review has already saved. */
public interface AfterReview {
    List<Reader> readers(AdmissionIdentity attempt, Runnable requireAuthority);

    void check(AdmissionIdentity attempt, UUID reader, JsonNode answer, Runnable requireAuthority);

    void store(
            AdmissionIdentity attempt,
            Supplier<Submission> submission,
            BiPredicate<UUID, JsonNode> answered,
            Runnable requireAuthority);

    static UUID readerId(UUID review, long person, Place place) {
        return UUID.nameUUIDFromBytes((review + "/" + person + "/" + place).getBytes(StandardCharsets.UTF_8));
    }

    enum Place {
        WORK,
        PAGE
    }

    record Reader(UUID id, String person, Place place, List<StoredResult> results, List<Said> said) {}

    record Said(Instant at, String text) {}

    record Practice(String key, String name, String text) {}

    record StoredResult(
            UUID id,
            Practice practice,
            ResultOutcome outcome,
            String reason,
            List<Problem> problems,
            @Nullable Example example) {}

    record Problem(String what, @Nullable String why, Severity severity, List<Evidence> evidence) {}

    record Evidence(int index, @Nullable String path, int startLine, int endLine, String quote) {}

    record Example(Evidence evidence, String note) {}

    record Piece(UUID reader, JsonNode answer) {}

    sealed interface Submission permits Pieces, Failure {}

    record Pieces(List<Piece> pieces) implements Submission {}

    record Failure(String reason, String message, @Nullable String at) implements Submission {}

    sealed interface Answer permits Nothing, WorkText, PageCards {}

    record Nothing(boolean nothing) implements Answer {}

    record WorkText(String text, List<UUID> results, List<Note> notes) implements Answer {}

    record Note(UUID result, int evidence, String text) {}

    record PageCards(List<Card> cards) implements Answer {}

    record Card(
            String practice,
            String title,
            String text,
            @Nullable String nextStep,
            List<UUID> results) {}
}
