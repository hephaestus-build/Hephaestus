package de.tum.cit.aet.hephaestus.platform.web;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A position in a list ordered by time and then by a UUID; clients hand it back and never read it. */
public record TimeUuidCursor(Instant at, UUID id) {
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    public String encode() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((at + "|" + id).getBytes(StandardCharsets.UTF_8));
    }

    /** The position a client handed back, or null for the first page. */
    public static @Nullable TimeUuidCursor decode(@Nullable String cursor) {
        if (cursor == null) return null;
        try {
            var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 2);
            if (parts.length != 2) throw invalid(null);
            var at = Instant.parse(parts[0]);
            // A time that PostgreSQL cannot hold is no position in a list.
            if (at.isBefore(Instant.EPOCH) || at.isAfter(LATEST)) throw invalid(null);
            return new TimeUuidCursor(at, UUID.fromString(parts[1]));
        } catch (IllegalArgumentException | DateTimeException e) {
            throw invalid(e);
        }
    }

    private static ResponseStatusException invalid(@Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "The cursor is not valid. Reload the list and try again.", cause);
    }
}
