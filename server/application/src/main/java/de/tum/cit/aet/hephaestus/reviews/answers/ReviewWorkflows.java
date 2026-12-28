package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The workflows that decide a result. A result can answer again only while all of them are unchanged. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewWorkflows {
    private final PracticeWorkflows workflows;

    /** The digest of the practice includes the workflows it calls. The two shipped ones can change without it. */
    public Map<String, String> digests(long workspaceId, ReviewAssignmentSnapshot assignment) {
        long version = assignment.practice().practiceVersionId();
        var content = workflows.forVersions(workspaceId, Set.of(version)).get(version);
        return content == null
                ? Map.of()
                : Map.of(
                        "review",
                        review().digest(),
                        "default",
                        workflows.defaultWorkflow().digest(),
                        "practice",
                        content.digest());
    }

    FrozenWorkflow review() {
        try {
            var files = Map.of(
                    "workflow.ts",
                    new ClassPathResource("workflows/review.ts").getContentAsString(StandardCharsets.UTF_8));
            var bytes = new TreeMap<String, byte[]>();
            files.forEach((path, content) -> bytes.put(path, content.getBytes(StandardCharsets.UTF_8)));
            return new FrozenWorkflow(ProvenanceDigest.rootDigestHex(bytes), files);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }

    record FrozenWorkflow(String digest, Map<String, String> files) {}
}
