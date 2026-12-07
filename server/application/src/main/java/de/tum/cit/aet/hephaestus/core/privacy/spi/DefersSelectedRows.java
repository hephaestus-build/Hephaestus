package de.tum.cit.aet.hephaestus.core.privacy.spi;

/**
 * A {@link PersonDataContributor} whose erase leaves a selected row for a later state, deciding by the row's current
 * state rather than by its frozen key alone. A store implements it when its step can succeed while a selected row stays
 * unerased, as the installation step does for a connection whose workspace still exists. Such a step's receipt does not
 * cover every selected row, so after a Resume it gets its whole frozen selection again. That run erases and counts every
 * selected row, also one that an earlier run erased, so Resume carries no earlier count: the run's count is the store's
 * full total. The registry checks the contributor itself, so a wrapper must not hide it.
 */
public interface DefersSelectedRows {}
