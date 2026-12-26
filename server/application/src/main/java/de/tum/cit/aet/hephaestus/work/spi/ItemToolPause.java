package de.tum.cit.aet.hephaestus.work.spi;

/** Says whether a provider paused this server's access to the tool of an item. */
public interface ItemToolPause {
    /**
     * Whether the provider paused the access, as GitHub does while its App is suspended. The stored work stays readable,
     * so {@link ItemSource#pin} can still answer. A review of the item waits, because its capture can need the tool, and
     * a failure of that capture says nothing about the work.
     */
    boolean paused(ItemRef item);
}
