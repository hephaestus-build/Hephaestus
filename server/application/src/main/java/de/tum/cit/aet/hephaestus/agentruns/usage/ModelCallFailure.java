package de.tum.cit.aet.hephaestus.agentruns.usage;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * A model call that failed, as the LLM proxy saw it, for every kind of work that calls a model. It holds no text of
 * the provider, the call or an exception.
 *
 * @param kind a closed kind of the proxy, such as {@link #UPSTREAM_STALLED}, the stream's
 *     outcome, or the exception's simple class name. That last form is an open set, so the kind stays a string.
 * @param status the HTTP status the provider answered; {@code null} when it answered none
 */
@NamedInterface(name = "catalog", propagate = false)
public record ModelCallFailure(String kind, @Nullable Integer status) {
    /**
     * The provider sent no byte for the idle bound of the call. The proxy also sends this text to the runner as an error
     * code, so it is a wire contract.
     */
    public static final String UPSTREAM_STALLED = "upstream_stalled";

    /**
     * The connection's breaker refuses calls after repeated failures. The proxy also sends this text to the runner as an
     * error code, so it is a wire contract.
     */
    public static final String UPSTREAM_PAUSED = "upstream_paused";

    /**
     * The call lost its place in its model pool, so the server stopped it. This says nothing about the provider. The
     * proxy also sends this text to the runner as an error code, so it is a wire contract.
     */
    public static final String CAPACITY_LEASE_ENDED = "capacity_lease_ended";

    /** The provider answered with a status other than 2xx. */
    public static final String UPSTREAM_STATUS = "upstream_status";

    /** The proxy answered the call with an error of its own, before or without the provider. */
    public static final String GATEWAY_ERROR = "gateway_error";

    /** The kind, and the status when the provider answered one, for a log line. */
    public String describe() {
        return status == null ? kind : kind + " " + status;
    }
}
