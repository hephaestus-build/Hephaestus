package de.tum.cit.aet.hephaestus.platform.web;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A list filter's time bounds. Either bound can be open, and equal bounds are allowed. A backwards window is a bad
 * request, because it would otherwise answer an empty page for no visible reason.
 */
public record TimeWindow(@Nullable Instant from, @Nullable Instant to) {
    public TimeWindow {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The start of the range must not be after its end.");
        }
    }
}
