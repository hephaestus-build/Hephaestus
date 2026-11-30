package de.tum.cit.aet.hephaestus.mentor.spi;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/** The typed input a transport renders from: the fixed copy of a kind, or an answer's text. */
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
            if (kind == EffectKind.ANSWER) throw new IllegalArgumentException("An answer renders its own text");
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
}
