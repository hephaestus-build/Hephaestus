package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.runtime.FeedbackWritingGuide;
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
        var files = Map.of("workflow.ts", resource("workflows/review.ts"));
        var bytes = new TreeMap<String, byte[]>();
        files.forEach((path, content) -> bytes.put(path, content.getBytes(StandardCharsets.UTF_8)));
        return new FrozenWorkflow(ProvenanceDigest.rootDigestHex(bytes), files);
    }

    record FrozenWorkflow(String digest, Map<String, String> files) {}

    Map<String, String> feedback() {
        return Map.of(
                "code", resource("workflows/feedback.ts"),
                "style", resource("agent/feedback-style.md") + "\n\n" + FeedbackWritingGuide.text(),
                "work", resource("agent/review-feedback-work.md"),
                "page", resource("agent/review-feedback-page.md"));
    }

    private static String resource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }
}
