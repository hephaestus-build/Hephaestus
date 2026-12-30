package de.tum.cit.aet.hephaestus.mentor.together;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** A saved send as its sender reads it. */
public record Intent(
        String key,
        String by,
        Kind kind,
        List<EntryKey> covers,
        List<String> dependsOn,
        long seen,
        State state,
        @Nullable String reason,
        @Nullable String receipt) {
    public enum Kind {
        TELL,
        TAKE_BACK,
    }

    public enum State {
        SAVED,
        ATTEMPTING,
        CONFIRMED,
        NOT_ATTEMPTED,
        /** The tool refused it and wrote nothing. */
        FAILED,
        /** Nobody could prove what the try did. */
        UNCERTAIN,
    }
}
