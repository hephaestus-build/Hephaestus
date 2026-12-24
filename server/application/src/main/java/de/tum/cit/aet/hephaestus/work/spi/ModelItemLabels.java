package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Collection;
import java.util.Map;

/**
 * An {@link ItemSource} whose labels can hold the words of a person who refuses AI. A model reads the labels of any
 * other source as a person does.
 */
public interface ModelItemLabels {
    /** The labels a model may read: without the words that the source's capture of the item would leave out. */
    Map<Long, ItemLabel> modelLabels(long workspaceId, Collection<ItemRef> items);
}
