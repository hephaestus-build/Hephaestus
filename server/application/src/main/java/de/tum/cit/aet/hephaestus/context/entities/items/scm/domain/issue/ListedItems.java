package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue;

import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * A complete list of the issues, or of the pull requests, of one repository at its provider. It decides what the mirror
 * shows, by one rule for GitHub and GitLab. An incomplete list never becomes one of these.
 *
 * @param numbers   the number of each listed item
 * @param publicIds the provider ID of each listed item that everybody who reads the repository may read
 */
public record ListedItems(Set<Integer> numbers, Set<Long> publicIds) {

    /**
     * Compares the list with the items that were stored before it was read. A later item can be missing in the list
     * without a deletion.
     *
     * <p>A hidden item is found by its ID, because a provider can give the number of a deleted item to a new one. An
     * item that is stored as confidential stays hidden: only a read of the item itself shows it again.
     */
    public ListedItemChanges changes(Collection<StoredItem> stored) {
        return new ListedItemChanges(
                stored.stream()
                        .filter(item -> item.deletedAt() == null && !numbers.contains(item.number()))
                        .map(StoredItem::number)
                        .toList(),
                stored.stream()
                        .filter(item ->
                                item.deletedAt() != null && !item.confidential() && publicIds.contains(item.nativeId()))
                        .map(StoredItem::nativeId)
                        .toList());
    }

    /**
     * Whether an item that a list hid stays hidden after an event about it. A late event can report what happened before
     * the item was deleted, so only a change after the start of the list shows the item. Both times come from the clock
     * of the provider. The list has its time in whole seconds, so a change in the same second proves nothing.
     *
     * @param listedAt   when the list that hid the item started
     * @param reportedAt when that happened what the event reports, null if the event does not say it
     */
    public static boolean keepsHidden(Instant listedAt, @Nullable Instant reportedAt) {
        return ProviderStateVersion.cannotReplace(
                reportedAt == null ? null : reportedAt.truncatedTo(ChronoUnit.SECONDS), listedAt);
    }
}
