package de.tum.cit.aet.hephaestus.work.spi;

/** Says whether access to an item's tool or channel is paused. */
public interface ItemToolPause {
    /**
     * A pause keeps the stored work, even if {@link ItemSource#pin} cannot read it until access resumes. A review of the item waits, because its capture can need the tool, and
     * a failure of that capture says nothing about the work.
     */
    boolean paused(ItemRef item);
}
