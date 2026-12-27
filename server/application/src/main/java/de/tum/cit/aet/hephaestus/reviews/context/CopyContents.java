package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the receipt of a copy says about its content: a copy counts only while its recorded files match {@code digest}.
 *
 * @param digest the digest of the complete list of recorded files ({@link AttemptInputs#digest})
 * @param attemptFiles the paths that were built for the attempt that holds the copy; the next attempt replaces them
 * @param expiresAt when no attempt may use the copy any more
 * @param directories the targets of the checkouts, which the recorded files leave out
 * @param checkouts the checkout digest of each target ({@link JobEvidenceFiles#checkoutDigests})
 * @param checkoutKeys how any server builds the checkout of each target again
 */
public record CopyContents(
        String digest,
        Set<String> attemptFiles,
        Instant expiresAt,
        List<String> directories,
        Map<String, String> checkouts,
        Map<String, CheckoutKey> checkoutKeys) {
    public CopyContents {
        attemptFiles = Set.copyOf(attemptFiles);
        directories = List.copyOf(directories);
        checkouts = Map.copyOf(checkouts);
        checkoutKeys = Map.copyOf(checkoutKeys);
    }

    /** The same copy with the files of another attempt. */
    CopyContents forAttempt(String completeDigest, Set<String> files) {
        return new CopyContents(completeDigest, files, expiresAt, directories, checkouts, checkoutKeys);
    }
}
