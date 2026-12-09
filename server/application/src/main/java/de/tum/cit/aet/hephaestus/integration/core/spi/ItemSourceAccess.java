package de.tum.cit.aet.hephaestus.integration.core.spi;

import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/** Checks current source permission without resolving an item version or capturing evidence. */
public interface ItemSourceAccess {
    Set<ItemKind> kinds();

    /** The check for {@link SourceReadAudience#PROCESSING}: every read by or for AI. */
    boolean permits(ItemRef item, SourceUsePurpose purpose);

    /**
     * The check for one audience. An adapter that has not decided what a human recorded standing may read refuses it,
     * so a new source never widens that read by omission.
     */
    default boolean permits(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
        return audience == SourceReadAudience.PROCESSING && permits(item, purpose);
    }

    /**
     * Whether {@link #permits} already checks each parent of an item, with the rule that fits that parent. A caller
     * then checks no parent itself.
     */
    default boolean checksParents() {
        return false;
    }

    /**
     * Whether what a result read of the item is withheld although {@link #permits} allows the item, because some
     * people keep only part of an item from AI.
     *
     * @param consulted the sources the result read, or null when it does not record them, which counts as every source
     * @param citedPaths the captured records the result quotes
     */
    default boolean withholds(
            ItemRef item,
            @Nullable Set<SourceKind> consulted,
            Collection<String> citedPaths,
            SourceReadAudience audience) {
        return false;
    }

    /**
     * Prepare checks that share reads across items in the caller's transaction. Each check runs when asked.
     * For an item left out of the map, the caller uses {@link #permits}.
     */
    default Map<ItemRef, BooleanSupplier> prepareChecks(
            Collection<ItemRef> items, SourceUsePurpose purpose, SourceReadAudience audience) {
        return Map.of();
    }
}
