package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Authority and citation data exchanged with Reviews. The adapter owns source resolution. */
public final class PinnedSources {
    private PinnedSources() {}

    public static String lines(String text, int from, int to) {
        if (to < from || from < 1) throw new IllegalArgumentException("Invalid evidence range");
        int start = 0;
        for (int i = 1; i < from; i++) {
            start = text.indexOf('\n', start) + 1;
            if (start == 0) throw new IllegalArgumentException("Invalid evidence range");
        }
        int end = start;
        for (int i = from; i < to; i++) {
            end = text.indexOf('\n', end) + 1;
            if (end == 0) throw new IllegalArgumentException("Invalid evidence range");
        }
        end = text.indexOf('\n', end);
        return text.substring(start, end < 0 ? text.length() : end);
    }

    /** The caller authenticates these values independently of the request body. Zero denotes the system principal. */
    public record Access(
            long workspaceId,
            long accountId,
            String ownerKind,
            String ownerId,
            long generation,
            String audience,
            @Nullable UUID savedCase) {
        public Access(
                long workspaceId, long accountId, String ownerKind, String ownerId, long generation, String audience) {
            this(workspaceId, accountId, ownerKind, ownerId, generation, audience, null);
        }

        public Access forCase(@Nullable UUID id) {
            return new Access(workspaceId, accountId, ownerKind, ownerId, generation, audience, id);
        }

        public UUID evidenceOwner(UUID review) {
            return savedCase == null ? review : savedCase;
        }

        public SourceOperations.Access authority() {
            if (savedCase != null)
                return new SourceOperations.Access(
                        workspaceId, accountId, "case", savedCase.toString(), generation, audience);
            return new SourceOperations.Access(workspaceId, accountId, ownerKind, ownerId, generation, audience);
        }

        public Access {
            if (workspaceId <= 0
                    || accountId < 0
                    || generation <= 0
                    || audience.isBlank()
                    || ownerId.isBlank()
                    || !Set.of("review", "run", "case").contains(ownerKind)) {
                throw new IllegalArgumentException("Invalid evidence authority");
            }
        }
    }

    /**
     * Source identifies this occurrence, including the side of a diff. Line numbers refer to the unchanged text.
     *
     * @param writers as in {@link SourceOperations.Entry}
     */
    public record Entry(
            String source,
            String revision,
            String path,
            String text,
            @Nullable String author,
            @Nullable String base,
            @Nullable String index,
            List<String> symbols,
            SourceKind kind,
            @Nullable CitationSide side,
            List<PersonIdentity> writers) {
        public static Entry of(SourceOperations.Entry source) {
            return new Entry(
                    source.source(),
                    source.revision(),
                    source.path(),
                    source.text(),
                    source.author(),
                    source.base(),
                    source.index(),
                    source.symbols(),
                    source.kind(),
                    source.side(),
                    source.writers());
        }

        /** Recover the exact source characters. A quotation can omit indentation, never code punctuation. */
        public String original(int from, int to, String quote) {
            if (quote.isBlank()
                    || quote.length() > 16384
                    || quote.chars().filter(c -> c == '\n').count() != to - from)
                throw new IllegalArgumentException("Invalid quote span");
            String span = lines(text, from, to);
            int first = span.indexOf(quote);
            if (first >= 0 && span.indexOf(quote, first + 1) < 0) return quote;
            boolean prose = path.endsWith(".md") || path.endsWith(".txt");
            int[] offsets = new int[span.length()];
            String normalized = normalized(span, prose, offsets);
            String excerpt = normalized(quote, prose, null);
            int position = normalized.indexOf(excerpt);
            if (position < 0 || excerpt.isBlank() || normalized.indexOf(excerpt, position + 1) >= 0)
                throw new IllegalArgumentException("Quote has no unique source location");
            return span.substring(offsets[position], offsets[position + excerpt.length() - 1] + 1);
        }

        private static String normalized(String text, boolean prose, int @Nullable [] offsets) {
            var result = new StringBuilder(text.length());
            boolean indent = true;
            for (int i = 0; i < text.length(); i++) {
                char value = text.charAt(i);
                if (indent && (value == ' ' || value == '\t')) continue;
                if (offsets != null) offsets[result.length()] = i;
                indent = value == '\n';
                result.append(
                        prose
                                ? switch (value) {
                                    case '‘', '’' -> '\'';
                                    case '“', '”' -> '"';
                                    case '\u00a0' -> ' ';
                                    default -> value;
                                }
                                : value);
            }
            return result.toString();
        }

        public Entry {
            symbols = List.copyOf(symbols);
            writers = List.copyOf(writers);
        }
    }
}
