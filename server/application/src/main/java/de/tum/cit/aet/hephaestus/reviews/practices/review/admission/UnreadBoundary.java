package de.tum.cit.aet.hephaestus.reviews.practices.review.admission;

import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadContent;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * A claim that something is absent, or that something holds for all of a source, over a capture that left out only
 * {@link UnreadContent}. The claim is true of the text that the capture read. It is admitted only when it says so:
 * the text the reader sees names each kind that the capture did not read, and so does the boundary of a search that
 * consulted the source. The claim then cannot be read as a statement about the pictures, videos, embeds or widgets.
 */
final class UnreadBoundary {
    private UnreadBoundary() {}

    /** The kinds of {@code unread} that the result does not name as the limit of its claim over {@code source}. */
    static Set<UnreadContent> unnamed(Set<UnreadContent> unread, Candidate candidate, SourceKind source) {
        var texts = readerTexts(candidate);
        var search = candidate.search();
        var boundary = search != null && search.consulted().contains(source) ? search.boundary() : null;
        var unnamed = EnumSet.noneOf(UnreadContent.class);
        for (var kind : unread) {
            boolean read = texts.stream().anyMatch(kind::namedIn);
            if (!read || (boundary != null && !kind.namedIn(boundary))) unnamed.add(kind);
        }
        return unnamed;
    }

    /** The kinds in words, for example "images and videos". */
    static String words(Set<UnreadContent> kinds) {
        var plural = kinds.stream().map(kind -> kind.word() + "s").toList();
        if (plural.size() < 2) return String.join("", plural);
        return String.join(", ", plural.subList(0, plural.size() - 1)) + " and " + plural.getLast();
    }

    /** What the result shows a reader: its summary and explanation, and each problem's. */
    private static List<String> readerTexts(Candidate candidate) {
        var texts = new ArrayList<String>();
        texts.add(candidate.summary());
        texts.add(candidate.explanation());
        for (var problem : candidate.problems()) {
            texts.add(problem.summary());
            texts.add(problem.explanation());
        }
        return texts;
    }
}
