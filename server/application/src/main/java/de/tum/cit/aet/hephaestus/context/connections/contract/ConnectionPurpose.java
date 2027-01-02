package de.tum.cit.aet.hephaestus.context.connections.contract;

/**
 * Why a caller needs the credential of a connection. A workspace that is not active reaches a provider only for a purpose
 * that {@code ConnectionConfig.purposesWhileInactive()} of the tool names. {@code InactiveWorkspaceArchTest} lists every
 * caller of such a purpose.
 */
public enum ConnectionPurpose {
    /** Everything else. It ends with the activity of the workspace. */
    WORK,
    /**
     * Takes back what Hephaestus wrote itself: a message that holds data of an erased person or answers a question that
     * its author deleted, or a reaction. Every tool is asked for it also while an admin pauses the connection.
     */
    PERSON_ERASURE,
    /** Tells a person that their withdrawal of consent is stored. */
    CONSENT_WITHDRAWAL,
    /** Reads what the provider already holds, before anything is sent again after a restore. */
    RESTORE_READBACK,
    /** Reads whether a write that already left reached the provider, and removes what it left unpublished. */
    STARTED_WRITE,
    /** Asks the provider whether it still accepts the credential, after a report that it ended. */
    CREDENTIAL_CHECK;

    /** Whether a paused connection still serves it. An erasure does not wait for the admin who paused the connection. */
    public boolean passesPause() {
        return this == PERSON_ERASURE;
    }

    /** Whether the connection records that its credential could be read or not. A restore must change no state. */
    public boolean recordsReadability() {
        return this != RESTORE_READBACK;
    }
}
