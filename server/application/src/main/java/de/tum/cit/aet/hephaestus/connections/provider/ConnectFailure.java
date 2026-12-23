package de.tum.cit.aet.hephaestus.connections.provider;

import java.util.Locale;
import org.springframework.modulith.NamedInterface;

/**
 * Why a connection that a person started at a provider did not finish. The browser gets only the {@link #code()}, and the
 * web app has the text for each one. The API description lists them all, so a code without a text fails a web test.
 */
@NamedInterface(name = "provider", propagate = false)
public enum ConnectFailure {
    UNKNOWN_KIND,
    ACCESS_DENIED,
    PROVIDER_ERROR,
    MISSING_STATE,
    BROWSER_UNCONFIRMED,
    INVALID_STATE,
    KIND_MISMATCH,
    MAINTENANCE,
    WORKSPACE_NOT_FOUND,
    /** The connection that the person started is not the present one any more: it was connected, disconnected or erased. */
    SUPERSEDED,
    PUBLIC_ADDRESS_NOT_CONFIRMED,
    PROVIDER_RESOURCE_PENDING,
    NOT_ALLOWED,
    BUSY,
    CONNECTED_ELSEWHERE,
    REMOVED_DATA_KEPT,
    TRANSITION_CONFLICT,
    STRATEGY_ERROR,
    /** A failure that leaves the person nothing to do but start again. */
    FINALIZE_FAILED,
    // Only one tool uses each code below, because the web text of the code names that tool.
    APP_REFUSED,
    TOKEN_ROTATION_ON,
    OWNER_APPROVAL_NEEDED,
    AUTHORIZATION_MISSING,
    NO_ACCESS,
    NOT_OWNER,
    NOT_CONFIRMED,
    INSTALLATION_UNUSABLE;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
