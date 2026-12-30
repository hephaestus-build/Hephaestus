package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.CursorTime;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Position;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Instant;

/** A later page must use the same end, reader and filters even when the caller supplied a relative range. */
record SourceActivityCursor(Instant end, Position before) {
    record Scope(long workspaceId, long accountId, SourceActivityService.Filters filters) {
        String encode(SystemSecrets secrets, Instant end, Position before) {
            String key = end + "|" + before.at() + "|" + before.itemId();
            return key + "|" + secrets.mac("source-activity", this + "|" + key);
        }

        SourceActivityCursor decode(SystemSecrets secrets, String cursor) {
            if (cursor.length() > 160) throw invalid();
            String[] parts = cursor.split("[|]", -1);
            if (parts.length != 4) throw invalid();
            try {
                var end = CursorTime.parse(parts[0]);
                var before = new Position(CursorTime.parse(parts[1]), Long.parseLong(parts[2]));
                if (!MessageDigest.isEqual(
                        cursor.getBytes(StandardCharsets.UTF_8),
                        encode(secrets, end, before).getBytes(StandardCharsets.UTF_8))) throw invalid();
                return new SourceActivityCursor(end, before);
            } catch (DateTimeException | NumberFormatException ignored) {
                throw invalid();
            }
        }

        private static InvalidInputException invalid() {
            return new InvalidInputException("Reload activity and try again.");
        }
    }
}
