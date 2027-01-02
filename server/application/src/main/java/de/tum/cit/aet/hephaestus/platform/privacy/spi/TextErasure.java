package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** Run outside a transaction under the exclusive copy fence, before the first destructive erasure step. */
public interface TextErasure {
    void erase(UUID requestId, PersonScope person);

    record Request(UUID requestId, long workspaceId, PersonScope person) {}

    /** A store owns its workspace queries, replacements and withdrawal of dependent results. */
    interface Store {
        /** Physical tables, qualified with their schema for integrations. */
        Set<String> tables();

        /** Supply each original text by the person, including earlier versions. Keep these until all stores finish. */
        void collect(Request request, Consumer<String> words);

        /** Return the number of replacements. Repeat calls after interruption must be safe. */
        long replace(Request request, UnaryOperator<String> redact);

        /**
         * Clear the texts of the person that no step of the erasure names. This runs once, outside a transaction, after
         * every workspace was searched. An earlier call would take the words that the search needs. Repeat calls must
         * be safe.
         */
        default void clear(PersonScope person) {}
    }
}
