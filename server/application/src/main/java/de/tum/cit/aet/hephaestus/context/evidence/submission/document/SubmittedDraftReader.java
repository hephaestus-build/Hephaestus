package de.tum.cit.aet.hephaestus.context.evidence.submission.document;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException.Reason.INVALID_INPUT;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException.Reason.UNSUPPORTED_KIND;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures.Draft;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusedException;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Reads a draft into exactly what a submission stores, so that a preview and a submission cannot differ. It refuses what
 * could not be stored whole, and it stores nothing.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SubmittedDraftReader {

    /** The January limits of one snapshot (ADR 0165), beside {@link BoardCaptures#MAX_DOCUMENT_BYTES}. */
    static final int MAX_ELEMENTS = 5000;

    /** What the database holds for one element, and what all elements of one snapshot may add up to. */
    static final int MAX_ELEMENT_BYTES = 2 * 1024 * 1024;

    static final int MAX_TEXT_BYTES = 8 * 1024 * 1024;

    /** A longer label is cut: it names an element, and the element's lines hold its words. */
    static final int MAX_LABEL_LENGTH = 500;

    static final int MAX_KIND_LENGTH = 64;

    private final List<SnapshotIndexer> indexers;

    /** What a submission stores of a draft, apart from the document itself. */
    public record Reading(
            @Nullable String title,
            String normalizerId,
            int normalizerVersion,
            List<SnapshotIndex.Element> elements,
            List<SnapshotIndex.Limitation> limitations) {}

    public Reading read(Draft draft) {
        var indexer = indexer(draft);
        @Nullable String title = title(draft.title());
        var index = index(indexer, draft.document());
        var normalizer = indexer.normalizer();
        int slash = normalizer.lastIndexOf('/');
        return new Reading(
                title,
                normalizer.substring(0, slash),
                Integer.parseInt(normalizer.substring(slash + 1)),
                elements(index.elements()),
                index.limitations());
    }

    /** The draft's board for practice scripts, or empty when its normalizer gives none. */
    public Optional<SnapshotBoard> board(Draft draft) {
        return indexer(draft).board(draft.document());
    }

    private SnapshotIndexer indexer(Draft draft) {
        return indexers.stream()
                .filter(candidate -> candidate.normalizer().equals(draft.normalizer())
                        && draft.kind().isCapturedWork()
                        && candidate.kinds().contains(draft.kind()))
                .findFirst()
                .orElseThrow(() -> new CaptureRefusedException(UNSUPPORTED_KIND));
    }

    private static SnapshotIndex index(SnapshotIndexer indexer, byte[] document) {
        if (document.length > BoardCaptures.MAX_DOCUMENT_BYTES) throw refused(SnapshotRefusal.TOO_LARGE);
        try {
            return indexer.index(document);
        } catch (SnapshotRefusedException e) {
            throw new CaptureRefusedException(e);
        }
    }

    /** The indexer's elements, checked for what the database and a reader of the tree rely on. */
    private static List<SnapshotIndex.Element> elements(List<SnapshotIndex.Element> elements) {
        if (elements.isEmpty()) throw invalid("This work holds nothing that a review can read.");
        if (elements.size() > MAX_ELEMENTS) throw refused(SnapshotRefusal.TOO_LARGE);
        requireNoParentCycle(elements);
        long total = 0;
        var stored = new ArrayList<SnapshotIndex.Element>(elements.size());
        for (var element : elements) {
            if (element.kind().length() > MAX_KIND_LENGTH
                    || !StorableText.isStorable(element.id())
                    || !StorableText.isStorable(element.kind())
                    || !StorableText.isStorable(element.label())
                    || !element.text().stream().allMatch(StorableText::isStorable))
                throw refused(SnapshotRefusal.MALFORMED);
            long bytes = element.text().size() - 1L;
            for (var line : element.text()) bytes += line.getBytes(StandardCharsets.UTF_8).length;
            total += bytes;
            if (bytes > MAX_ELEMENT_BYTES || total > MAX_TEXT_BYTES) throw refused(SnapshotRefusal.TOO_LARGE);
            stored.add(new SnapshotIndex.Element(
                    element.id(), element.kind(), cut(element.label()), element.parentId(), element.text()));
        }
        return List.copyOf(stored);
    }

    /** Every parent exists, as the index holds; no element may also be its own ancestor. */
    private static void requireNoParentCycle(List<SnapshotIndex.Element> elements) {
        var parents = new HashMap<String, @Nullable String>();
        for (var element : elements) parents.put(element.id(), element.parentId());
        var rooted = new HashSet<String>();
        for (var element : elements) {
            var path = new HashSet<String>();
            @Nullable String next = element.id();
            while (next != null && !rooted.contains(next)) {
                if (!path.add(next)) throw refused(SnapshotRefusal.MALFORMED);
                next = parents.get(next);
            }
            rooted.addAll(path);
        }
    }

    private static @Nullable String title(@Nullable String title) {
        if (title == null) return null;
        var stripped = title.strip();
        if (isBlank(stripped)) return null;
        if (stripped.codePointCount(0, stripped.length()) > BoardCaptures.MAX_TITLE_LENGTH
                || !StorableText.isStorable(stripped)
                || stripped.codePoints().anyMatch(Character::isISOControl))
            throw invalid("A title is one line of at most 200 characters.");
        return stripped;
    }

    /** Every space that the database counts as one, so that a text it would refuse as blank reads as absent here. */
    private static boolean isBlank(String text) {
        return text.codePoints()
                .allMatch(point -> Character.isWhitespace(point) || Character.isSpaceChar(point) || point == 0x85);
    }

    private static String cut(String label) {
        if (label.codePointCount(0, label.length()) <= MAX_LABEL_LENGTH) return label;
        return label.substring(0, label.offsetByCodePoints(0, MAX_LABEL_LENGTH - 1)) + "…";
    }

    private static CaptureRefusedException invalid(String detail) {
        return new CaptureRefusedException(INVALID_INPUT, detail);
    }

    private static CaptureRefusedException refused(SnapshotRefusal refusal) {
        return new CaptureRefusedException(refusal);
    }
}
