package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a reader can ask Hephaestus to do with one work item now. The owner of an action supplies this. Where no owner
 * runs, a caller leaves the actions out and does not show an empty list.
 *
 * <p>The answer can be out of date when the reader acts, so the owner checks again then.
 */
public interface ItemActions {
    /**
     * Reads only, and calls no provider. The caller has already checked that the reader can open the item, and holds no
     * transaction.
     *
     * @param accountId the account of the reader, who makes the current request
     */
    List<ItemAction> forReader(long workspaceId, long accountId, long itemId);

    /**
     * @param kind the stable name of the action
     * @param reason why the reader cannot take the action, as one sentence for them; null when it is allowed. It never
     *     tells the AI choice of another person
     */
    record ItemAction(
            String kind, boolean allowed, @Nullable String reason) {
        public ItemAction {
            if (allowed == (reason != null))
                throw new IllegalArgumentException("An action is allowed, or it has a reason why not");
        }
    }
}
