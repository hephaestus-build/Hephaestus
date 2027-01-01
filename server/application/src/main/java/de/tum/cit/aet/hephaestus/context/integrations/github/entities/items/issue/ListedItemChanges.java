package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import java.util.List;

/**
 * What a complete list changes in the mirror.
 *
 * @param hide the numbers of the visible items that the list does not name
 * @param show the numbers of the hidden items that the list names
 */
public record ListedItemChanges(List<Integer> hide, List<Integer> show) {}
