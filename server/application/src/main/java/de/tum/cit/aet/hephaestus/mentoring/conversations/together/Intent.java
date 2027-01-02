package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A saved send as its sender reads it.
 *
 * @param parts for each covered entry the parts of the text that tell it: {@code summary}, or {@code n0}, {@code n1}
 *     for the notes in their order
 */
public record Intent(
        String key,
        String by,
        Kind kind,
        List<EntryKey> covers,
        List<List<String>> parts,
        List<String> dependsOn,
        long seen,
        State state,
        @Nullable String reason,
        @Nullable String receipt) {
    public enum Kind {
        TELL,
        TAKE_BACK,
    }

    public enum State implements Lifecycle<State> {
        SAVED,
        ATTEMPTING,
        CONFIRMED,
        NOT_ATTEMPTED,
        /** The tool refused it and wrote nothing. */
        FAILED,
        /** Nobody could prove what the try did. */
        UNCERTAIN;

        private static final Map<State, Set<State>> LEGAL = Map.of(
                SAVED, Set.of(ATTEMPTING, CONFIRMED, NOT_ATTEMPTED, FAILED, UNCERTAIN),
                ATTEMPTING, Set.of(CONFIRMED, NOT_ATTEMPTED, FAILED, UNCERTAIN),
                UNCERTAIN, Set.of(CONFIRMED, NOT_ATTEMPTED),
                NOT_ATTEMPTED, Set.of(CONFIRMED),
                FAILED, Set.of(CONFIRMED),
                CONFIRMED, Set.of());

        @Override
        public boolean canTransitionTo(State next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
