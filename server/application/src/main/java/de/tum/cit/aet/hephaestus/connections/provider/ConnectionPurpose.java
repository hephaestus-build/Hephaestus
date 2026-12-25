package de.tum.cit.aet.hephaestus.connections.provider;

import org.springframework.modulith.NamedInterface;

/**
 * Why a caller needs the credential of a connection. A workspace that is not active reaches a provider only for a purpose
 * that {@link ConnectionConfig#purposesWhileInactive()} of the tool names. {@code InactiveWorkspaceArchTest} lists every
 * caller of such a purpose.
 */
@NamedInterface(name = "provider", propagate = false)
public enum ConnectionPurpose {
    /** Everything else. It ends with the activity of the workspace. */
    WORK,
    /** Deletes the messages of the app that hold data of an erased person or answer a question that its author deleted. */
    PERSON_ERASURE,
    /** Tells a person that their withdrawal of consent is stored. */
    CONSENT_WITHDRAWAL,
    /** Reads what the provider already holds, before anything is sent again after a restore. */
    RESTORE_READBACK,
    /** Reads whether a write that already left reached the provider, and removes what it left unpublished. */
    STARTED_WRITE,
    /** Asks the provider whether it still accepts the credential, after a report that it ended. */
    CREDENTIAL_CHECK;

    /** Whether the connection records that its credential could be read or not. A restore must change no state. */
    public boolean recordsReadability() {
        return this != RESTORE_READBACK;
    }
}
