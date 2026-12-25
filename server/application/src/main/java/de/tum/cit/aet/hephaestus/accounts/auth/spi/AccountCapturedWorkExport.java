package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Reads the work that the owner captured for a private review, also in a workspace that the owner left. */
public interface AccountCapturedWorkExport {
    List<Version> versions(long accountId);

    /**
     * One captured version, oldest first.
     *
     * @param extent WHOLE_PAGE when the owner sent the whole page, PART_OF_PAGE when they sent less
     * @param content exactly the bytes that the owner sent
     */
    @SuppressWarnings("ArrayRecordComponent") // Written to the export once, never compared.
    record Version(
            String workspace,
            UUID versionId,
            String kind,
            @Nullable String title,
            String extent,
            Instant capturedAt,
            Instant expiresAt,
            byte[] content) {}
}
