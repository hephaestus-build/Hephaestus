package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The workflows that decide a result. A result can answer again only while all of them are unchanged. */
@Component
@ConditionalOnServerRole
public class ReviewWorkflows {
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
