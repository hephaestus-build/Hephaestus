package de.tum.cit.aet.hephaestus.reviews.handler.spi;

import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxException;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;

/**
 * The immutable, disk-backed folder retained for one attempt through admission.
 *
 * @param copiesExpireAt the fixed expiry of the occasion record these inputs copy; later copies become ineligible
 *     at it, and the existing sweep removes expired retained files once their runtime lease permits it.
 *     Null when the inputs copy no retained occasion record
 */
@NamedInterface(name = "evidence", propagate = false)
public record PreparedJobInputs(
        Map<String, Path> filesOnDisk,
        List<EvidenceDirectory> directories,
        List<AutoCloseable> cleanups,
        @Nullable JobFolderIndex folderIndex,
        @Nullable AutomatedReviewReadinessReport automatedReviewReadinessReport,
        @Nullable Instant copiesExpireAt,
        @Nullable List<UnreadIssue> unreadIssues)
        implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PreparedJobInputs.class);

    public PreparedJobInputs {
        filesOnDisk = Collections.unmodifiableMap(new LinkedHashMap<>(filesOnDisk));
        directories = List.copyOf(directories);
        cleanups = List.copyOf(cleanups);
        if (unreadIssues != null) unreadIssues = List.copyOf(unreadIssues);
    }

    public PreparedJobInputs(
            Map<String, Path> filesOnDisk,
            List<EvidenceDirectory> directories,
            List<AutoCloseable> cleanups,
            @Nullable JobFolderIndex folderIndex,
            @Nullable AutomatedReviewReadinessReport automatedReviewReadinessReport) {
        this(filesOnDisk, directories, cleanups, folderIndex, automatedReviewReadinessReport, null, null);
    }

    public Map<String, Path> directoryPaths() {
        var paths = new LinkedHashMap<String, Path>();
        for (var directory : directories) {
            if (paths.putIfAbsent(directory.target(), directory.source()) != null)
                throw new SandboxException("Overlapping workspace directories");
        }
        return Collections.unmodifiableMap(paths);
    }

    @Override
    public void close() {
        for (AutoCloseable cleanup : cleanups) {
            try {
                cleanup.close();
            } catch (Exception exception) {
                log.warn("Could not release the job folder", exception);
            }
        }
    }
}
