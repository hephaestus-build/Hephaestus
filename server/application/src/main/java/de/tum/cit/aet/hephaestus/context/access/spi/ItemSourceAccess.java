package de.tum.cit.aet.hephaestus.context.access.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Checks current source permission without resolving an item version or capturing evidence. */
public interface ItemSourceAccess {
    Set<ItemKind> kinds();

    static boolean owns(ItemSourceAccess reader, ItemRef item) {
        if (!reader.kinds().contains(item.kind())) return false;
        if (!item.kind().isDocument()) return true;
        return item.connectionId() != null && reader instanceof WorkPins source && source.supports(item);
    }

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
     * The items of one workspace among {@code items} of which some person keeps a part from {@code audience}, although
     * {@link #permits} can allow the item. {@link #readsWithholdablePart} says whether a result read that part.
     */
    default Set<ItemRef> partlyWithheld(Collection<ItemRef> items, SourceReadAudience audience) {
        return Set.of();
    }

    /**
     * The items among {@code items} of one workspace where an erasure removed an author of the part that
     * {@link #partlyWithheld} is about. Nothing names that person any more, so nobody can ask what they allow.
     */
    default Set<ItemRef> partlyErased(Collection<ItemRef> items) {
        return Set.of();
    }

    /**
     * Whether a result that read {@code consulted} and quotes the captured records {@code citedPaths} read the part of
     * an item that {@link #partlyWithheld} is about.
     */
    default boolean readsWithholdablePart(Set<SourceKind> consulted, Collection<String> citedPaths) {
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
