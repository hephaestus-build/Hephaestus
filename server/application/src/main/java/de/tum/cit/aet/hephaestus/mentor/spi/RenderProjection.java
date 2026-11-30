package de.tum.cit.aet.hephaestus.mentor.spi;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The typed input a transport renders from: the fixed copy of a kind, an answer's text, or the removal of a post. */
public sealed interface RenderProjection {
    /** The effect kind this projection renders. It equals the intent's kind. */
    EffectKind kind();

    /**
     * The transport's fixed copy for the kind, with no source-derived text: a receipt, the retention notice, the app-only
     * continuation or a failure. The copy lives in the transport, keyed by the kind.
     */
    record FixedText(EffectKind kind) implements RenderProjection {
        public FixedText {
            Objects.requireNonNull(kind, "kind");
            if (kind == EffectKind.ANSWER || kind == EffectKind.RETRACT) {
                throw new IllegalArgumentException(kind + " has its own shape");
            }
        }
    }

    /**
     * The committed, authorized answer: its message in the runtime's store, which the vote buttons carry, its body, and
     * whether the fixed app continuation goes in the same post. The text is the only source-derived field. The transport
     * compares the digest at the write fence with the one it rendered from.
     */
    record Answer(UUID answerId, String text, String textDigest, boolean appContinuation) implements RenderProjection {
        public Answer {
            Objects.requireNonNull(answerId, "answerId");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(textDigest, "textDigest");
            if (text.isBlank()) throw new IllegalArgumentException("An answer has text");
            if (!textDigest.equals(digest(text))) {
                throw new IllegalArgumentException("The digest is not the digest of the text");
            }
        }

        public static Answer of(UUID answerId, String text, boolean appContinuation) {
            return new Answer(answerId, text, digest(text), appContinuation);
        }

        @Override
        public EffectKind kind() {
            return EffectKind.ANSWER;
        }

        /** Names the answer by its id and digest. The text is the person's conversation and stays out of logs. */
        @Override
        public String toString() {
            return "Answer[answerId=%s, textDigest=%s, appContinuation=%s]"
                    .formatted(answerId, textDigest, appContinuation);
        }

        /**
         * SHA-256 over the UTF-8 bytes of the text exactly as stored, as 64 lowercase hex characters. There is no
         * normalization: pre-render and the write fence read the same stored row, so any changed byte must show. Text
         * with an unpaired surrogate is refused, because its UTF-8 encoding would replace it and two texts would share
         * one digest.
         */
        public static String digest(String text) {
            if (!wellFormed(text)) throw new IllegalArgumentException("The text is not well-formed UTF-16");
            try {
                return HexFormat.of()
                        .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException missing) {
                throw new IllegalStateException(missing);
            }
        }

        private static boolean wellFormed(String text) {
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 == text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) return false;
                    i++;
                } else if (Character.isLowSurrogate(c)) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * The removal of the original effect's post, by ids only. The transport deletes the post that the original's marker
     * confirms, at {@code originalProviderRef} when the original was delivered with a receipt, else at the post that
     * readback by {@code originalMarker} finds. The transport owns the age limit of a deleted question's reply, and ends
     * one too old to delete without a provider call. An erasure has no age limit.
     */
    record Retract(
            EffectRef original,
            String originalMarker,
            @Nullable String originalProviderRef,
            RetractReason reason) implements RenderProjection {
        public Retract {
            Objects.requireNonNull(original, "original");
            Objects.requireNonNull(originalMarker, "originalMarker");
            Objects.requireNonNull(reason, "reason");
            if (originalMarker.isBlank()) throw new IllegalArgumentException("A retract finds its post by the marker");
            if (originalProviderRef != null && originalProviderRef.isBlank()) {
                throw new IllegalArgumentException("A receipt is absent or names the post");
            }
        }

        @Override
        public EffectKind kind() {
            return EffectKind.RETRACT;
        }
    }
}
