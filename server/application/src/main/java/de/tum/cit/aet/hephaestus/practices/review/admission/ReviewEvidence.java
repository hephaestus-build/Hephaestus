package de.tum.cit.aet.hephaestus.practices.review.admission;

import de.tum.cit.aet.hephaestus.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.practices.spi.ReadReceipt;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Reads bound to one attempt. A failed read cannot establish a fact about the work. */
public interface ReviewEvidence {
    long workspaceId();

    @Nullable
    JsonNode capture();

    Optional<String> readText(String path, String sha256);

    EvidenceDirectory verificationDirectory();

    JobFolderIndex registerReadReceipts(
            JobFolderIndex manifest, List<ReadReceipt> receipts, ClasspathSourceCatalogRegistry catalogs);

    Optional<String> capturedCheckoutDigest(ReadReceipt search);
}
