package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceCopies;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Rebuild only the checkout of the recorded commit, under the attempt's existing copy fence. */
@Component
@RequiredArgsConstructor
public class CaseEvidence {
    private final AttemptInputs inputs;
    private final EvidenceCopies copies;

    public PreparedEvidence prepare(long workspace, CaseFiles.Saved saved) {
        var source = saved.source();
        if (source.checkouts().isEmpty()) return new PreparedEvidence(saved.files(), source.manifest());
        try {
            var copy = copies.directory(workspace);
            try {
                var directories = new ArrayList<EvidenceDirectory>();
                for (var entry : source.checkouts().entrySet()) {
                    String name = entry.getKey();
                    var destination = EvidenceFolders.safePath(copy.path(), name.substring(0, name.length() - 1));
                    var directory = new EvidenceDirectory(name, destination, entry.getValue());
                    var expected = source.digests().get(name);
                    if (expected == null) throw CaseFiles.incomplete();
                    inputs.copyCheckout(
                            workspace,
                            entry.getValue(),
                            destination,
                            built -> JobEvidenceFiles.checkoutDigest(built, JobEvidenceFiles.SEARCH_PROOF_BYTES)
                                    .equals(Optional.of(expected)));
                    directories.add(directory);
                }
                return new PreparedEvidence(saved.files(), Map.of(), List.of(copy), source.manifest(), directories);
            } catch (RuntimeException | Error failure) {
                copy.close();
                throw failure;
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
