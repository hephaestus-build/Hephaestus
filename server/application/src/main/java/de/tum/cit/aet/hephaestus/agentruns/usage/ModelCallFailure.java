package de.tum.cit.aet.hephaestus.agentruns.usage;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * A model call that failed. It holds no text of the provider, the call or an exception.
 *
 * @param kind {@link #UPSTREAM_STATUS}, or the exception's simple class name. That form is an open set, so the kind stays a
 *     string. A row of an earlier release can hold another kind.
 * @param status the HTTP status the provider answered; {@code null} when it answered none
 */
@NamedInterface(name = "catalog", propagate = false)
public record ModelCallFailure(String kind, @Nullable Integer status) {
    /** The provider answered with a status other than 2xx. */
    public static final String UPSTREAM_STATUS = "upstream_status";

    /** The kind, and the status when the provider answered one, for a log line. */
    public String describe() {
        return status == null ? kind : kind + " " + status;
    }
}
