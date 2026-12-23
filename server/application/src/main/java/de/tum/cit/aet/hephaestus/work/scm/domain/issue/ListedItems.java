package de.tum.cit.aet.hephaestus.work.scm.domain.issue;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * A complete list of the issues, or of the pull requests, of one repository at its provider. It decides what the mirror
 * shows, by one rule for GitHub and GitLab. An incomplete list never becomes one of these.
 *
 * @param numbers   the number of each listed item
 * @param publicIds the provider ID of each listed item that everybody who reads the repository may read
 */
public record ListedItems(Set<Integer> numbers, Set<Long> publicIds) {

    /**
     * @param hide the numbers of the visible items that the list does not name
     * @param show the provider IDs of the hidden items that the list names
     */
    public record Changes(List<Integer> hide, List<Long> show) {}

    /**
     * Compares the list with the items that were stored before it was read. A later item can be missing in the list
     * without a deletion.
     *
     * <p>A hidden item is found by its ID, because a provider can give the number of a deleted item to a new one. An
     * item that is stored as confidential stays hidden: only a read of the item itself shows it again.
     */
    public Changes changes(Collection<StoredItem> stored) {
        return new Changes(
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
}
