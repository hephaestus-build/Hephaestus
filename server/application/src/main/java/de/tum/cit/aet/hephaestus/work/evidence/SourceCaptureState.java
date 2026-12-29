package de.tum.cit.aet.hephaestus.work.evidence;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** How a source turned out for one capture: available with its facts, or absent with a reason. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "availability")
@JsonSubTypes({
    @JsonSubTypes.Type(value = SourceCaptureState.Available.class, name = "AVAILABLE"),
    @JsonSubTypes.Type(value = SourceCaptureState.NotCollected.class, name = "NOT_COLLECTED"),
    @JsonSubTypes.Type(value = SourceCaptureState.Unavailable.class, name = "UNAVAILABLE"),
    @JsonSubTypes.Type(value = SourceCaptureState.Redacted.class, name = "REDACTED"),
    @JsonSubTypes.Type(value = SourceCaptureState.CollectionError.class, name = "COLLECTION_ERROR"),
})
public sealed interface SourceCaptureState
        permits SourceCaptureState.Available,
                SourceCaptureState.NotCollected,
                SourceCaptureState.Unavailable,
                SourceCaptureState.Redacted,
                SourceCaptureState.CollectionError {
    /**
     * @param limitations what this capture could not include, named so a {@code PARTIAL} completeness
     *                    says <em>what</em> is missing rather than only that something is. Empty for a
     *                    {@code COMPLETE} capture; a non-empty list with {@code COMPLETE} would claim
     *                    the whole scope and admit an omission in the same breath, so it is rejected.
     * @param extent how much of the work the sender put into the capture, for a source whose sender can say so,
     *               {@code NOT_KNOWN} where that sender did not; null for every other source. It is a fact beside
     *               {@code completeness} and changes nothing about it.
     */
    record Available(
            SourceContentState content,
            SourceCompleteness completeness,
            SourceCaptureFacts facts,
            List<String> limitations,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            SourceExtent extent)
            implements SourceCaptureState {
        /** The limitation of a capture that left out the words of people who refuse AI processing of them. */
        public static final String WORDS_LEFT_OUT = "WORDS_LEFT_OUT";

        /** Every linked item that was found is whole, but the links might not name every related item. */
        public static final String LINKED_WORK_NOT_PROVEN_COMPLETE = "LINKED_WORK_NOT_PROVEN_COMPLETE";

        public Available(SourceContentState content, SourceCompleteness completeness, SourceCaptureFacts facts) {
            this(content, completeness, facts, List.of());
        }

        public Available(
                SourceContentState content,
                SourceCompleteness completeness,
                SourceCaptureFacts facts,
                List<String> limitations) {
            this(content, completeness, facts, limitations, null);
        }

        /**
         * Whether the source meets a requirement for a complete source: it is complete, or the only thing it lacks is
         * the words of people who refuse AI processing of them (ADR 0178 § Update — 2026-12-22). Anything else it
         * lacks, such as a truncation, still counts. So every collector that reports {@code PARTIAL} names each of its
         * causes: a source that names only left-out words lacks nothing else.
         */
        public boolean readsAsComplete() {
            return completeness == SourceCompleteness.COMPLETE
                    || (completeness == SourceCompleteness.PARTIAL && limitations.equals(List.of(WORDS_LEFT_OUT)));
        }

        public Available {
            Objects.requireNonNull(content, "content");
            Objects.requireNonNull(completeness, "completeness");
            Objects.requireNonNull(facts, "facts");
            limitations = List.copyOf(Objects.requireNonNull(limitations, "limitations"));
            if (limitations.stream().anyMatch(code -> code == null || code.isBlank())) {
                throw new IllegalArgumentException("A capture limitation must be a non-blank code");
            }
            if (completeness == SourceCompleteness.COMPLETE && !limitations.isEmpty()) {
                throw new IllegalArgumentException("A COMPLETE capture cannot also report limitations: " + limitations);
            }
        }
    }

    record NotCollected(SourceAbsenceReason reasonCode) implements SourceCaptureState {
        public NotCollected {
            Objects.requireNonNull(reasonCode, "reason code");
        }
    }

    record Unavailable(SourceAbsenceReason reasonCode) implements SourceCaptureState {
        public Unavailable {
            Objects.requireNonNull(reasonCode, "reason code");
        }
    }

    record Redacted(SourceAbsenceReason reasonCode) implements SourceCaptureState {
        public Redacted {
            Objects.requireNonNull(reasonCode, "reason code");
        }
    }

    record CollectionError(SourceAbsenceReason errorCode) implements SourceCaptureState {
        public CollectionError {
            Objects.requireNonNull(errorCode, "error code");
        }
    }
}
