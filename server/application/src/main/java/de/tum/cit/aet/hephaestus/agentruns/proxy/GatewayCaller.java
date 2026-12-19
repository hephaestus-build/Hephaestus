package de.tum.cit.aet.hephaestus.agentruns.proxy;

import org.jspecify.annotations.Nullable;

/**
 * A caller whose attempt credential the model gateway verified. The routes of the gateway trust any principal of this
 * type, so only the gateway's own identity extends it. It is a class because a lambda could implement an interface.
 */
public abstract class GatewayCaller {
    /** The review attempt that the credential names; {@code null} for any other caller. */
    public abstract @Nullable ProxyAttempt job();
}
