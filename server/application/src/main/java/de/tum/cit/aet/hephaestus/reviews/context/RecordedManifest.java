package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.DigestInputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.JacksonIOException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Reads the index of a copy without keeping the checkout's inventory in each concurrent answer. */
public record RecordedManifest(JobFolderIndex index, Set<String> incompleteChanges) {
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    static String manifestDigest(List<AttemptInputs.RecordedFile> files) {
        return files.stream()
                .filter(file -> file.path().equals(SandboxLayout.MANIFEST_PATH))
                .map(AttemptInputs.RecordedFile::sha256)
                .findFirst()
                .orElseThrow(() -> new CheckoutUnverifiedException(
                        CheckoutUnverifiedException.Reason.UNAVAILABLE, "The copy has no recorded manifest"));
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser can quote paths of the captured work.
    static RecordedManifest read(InputStream bytes, String digest, Set<String> paths, @Nullable SourceKind change) {
        var input = new DigestInputStream(bytes, ProvenanceDigest.sha256());
        try (var parser = JSON.createParser(input)) {
            var index = JSON.createObjectNode();
            var changes = new HashSet<String>();
            var omitted = new HashSet<String>();
            if (parser.nextToken() != JsonToken.START_OBJECT) throw invalid();
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                String name = parser.currentName();
                if (index.has(name)) throw invalid();
                var token = parser.nextToken();
                if (!"citableTexts".equals(name)) {
                    index.set(name, JSON.readTree(parser));
                    continue;
                }
                if (token != JsonToken.START_ARRAY) throw invalid();
                var selected = index.putArray(name);
                while (parser.nextToken() == JsonToken.START_OBJECT) {
                    var text = JSON.readTree(parser);
                    String source = text.path("source").asString("");
                    boolean version = text.path("commit").isString();
                    boolean old = "OLD".equals(text.path("side").asString(""));
                    if (version && old) changes.add(source);
                    if (paths.contains(text.path("path").asString(""))
                            || (version && change != null && change.value().equals(source))) selected.add(text);
                    else if (version && !old) omitted.add(source);
                }
                if (parser.currentToken() != JsonToken.END_ARRAY) throw invalid();
            }
            if (parser.currentToken() != JsonToken.END_OBJECT
                    || parser.nextToken() != null
                    || !index.has("citableTexts")
                    || !digest.equals(ProvenanceDigest.hex(input.getMessageDigest()))) throw invalid();
            // An earlier quote can move to another path in a two-sided source. An incomplete search proves no absence.
            changes.retainAll(omitted);
            return new RecordedManifest(JSON.treeToValue(index, JobFolderIndex.class), Set.copyOf(changes));
        } catch (JacksonIOException failure) {
            throw new UncheckedIOException(failure.getCause());
        } catch (JacksonException malformed) {
            throw invalid();
        }
    }

    static CheckoutUnverifiedException invalid() {
        return new CheckoutUnverifiedException(
                CheckoutUnverifiedException.Reason.MISMATCH, "The manifest differs from the recorded copy");
    }
}
