package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;

/** The scope stamp as a request or an effect stores it. {@link MentorAttempts#stamp} rebuilds the stamp from it. */
interface ScopeColumns extends ScopePlaceColumns {
    long getScopeAccountGeneration();

    long getScopeReaderEpoch();

    long getScopeConsentEpoch();

    String getScopeAuthority();

    @Nullable
    String getScopeNativeActorId();
}
