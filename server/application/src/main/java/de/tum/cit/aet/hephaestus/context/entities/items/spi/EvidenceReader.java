package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.platform.security.HiddenCharacters;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** An adapter verifies the source and reader again before returning even the quote. */
public interface EvidenceReader {
    boolean supports(ItemKind kind);

    interface Local extends EvidenceReader {
        Set<SourceKind> sources(Citation citation);

        EvidencePiece read(Request request);
    }

    interface Checked extends EvidenceReader {
        /** Obtain proof outside the snapshot. Only the returned read runs in the new, authorized snapshot. */
        Optional<Supplier<EvidencePiece>> authorize(Request request);
    }

    record Request(
            ItemRef item,
            long reader,
            String version,
            @Nullable Instant observedAt,
            Set<SourceKind> currentSources,
            @Nullable Citation citation,
            boolean discussion) {
        public Request withSources(Set<SourceKind> sources) {
            return new Request(item, reader, version, observedAt, sources, citation, discussion);
        }
    }

    record Citation(
            SourceKind source,
            String path,
            @Nullable String commit,
            @Nullable CitationSide side,
            int startLine,
            int endLine,
            String quote,
            String digest) {
        public EvidencePiece quoteOnly() {
            return new EvidencePiece.Quote("QUOTE", plain(quote), List.of("The surrounding text isn’t available."));
        }

        /** A digest identifies a file or a field. The line range must identify a single occurrence inside it. */
        public boolean matches(String text) {
            var marked = HiddenCharacters.mark(text);
            if (!CanonicalDigest.sha256Hex(marked).equals(digest)
                    || startLine < 1
                    || endLine < startLine
                    || endLine - startLine
                            != quote.chars().filter(c -> c == '\n').count()) return false;
            int first = 0;
            for (int i = 1; i < startLine; i++) {
                first = marked.indexOf('\n', first) + 1;
                if (first == 0) return false;
            }
            int next = marked.indexOf('\n', first);
            int found = marked.indexOf(quote, first);
            if (found < 0 || (next >= 0 && found > next)) return false;
            int again = marked.indexOf(quote, found + 1);
            return again < 0 || (next >= 0 && again > next);
        }
    }

    static String plain(String text) {
        return CredentialForm.mask(HiddenCharacters.mark(text));
    }
}
