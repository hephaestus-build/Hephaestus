package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingQuotesRepository.Read;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingQuotesRepository.Source;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Node;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/**
 * The rule of {@link CheckReaders} for the quotes inside a stored text that was written from Findings: a statement, or
 * feedback. A stored text does not name the source of each quote. So when one source of its Findings is closed to the
 * reader, every quoted block goes, and each shorter quote that repeats the words of a closed source. What an open source
 * also contains stays, such as the name of a function in the reviewed work. When nobody can know the closed words, each
 * shorter quote goes that no open source contains. The prose stays: it is for the reader, whatever their tool access is.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
public class QuotesInText {
    public static final String HIDDEN = "[This quote is hidden because you can’t open its source now.]";

    /** A shorter line, such as a closing bracket, is also in prose that quotes nothing. */
    private static final int SHORTEST_LINE = 8;

    private static final Parser MARKDOWN = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();
    private static final Pattern QUOTED = Pattern.compile("“([^“”\\n]+)”|\"([^\"\\n]+)\"");
    private static final Pattern LEFT_OUT = Pattern.compile("…|\\.{3}");
    private static final Pattern AROUND_WORDS = Pattern.compile("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$");

    private final FindingQuotesRepository findings;

    /**
     * What the reader may see of each text.
     *
     * @param texts all versions of Findings that each text was written from, by the key of the text. A text without one,
     *     or with one that is gone, has unknown sources, and those are closed.
     */
    public <K> Map<K, Words> of(long workspaceId, Map<K, ? extends Collection<UUID>> texts, QuoteAccess access) {
        var ids = texts.values().stream().flatMap(Collection::stream).distinct().toList();
        if (ids.isEmpty())
            return texts.keySet().stream().collect(Collectors.toMap(Function.identity(), _ -> Words.UNKNOWN));
        var sources = findings.sources(workspaceId, ids);
        var ofFinding = new HashMap<UUID, Words>();
        sources.forEach((id, all) -> ofFinding.put(id, words(all, access)));
        withTheirWork(workspaceId, sources, ofFinding, access);
        return texts.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        text -> text.getValue().stream()
                                .map(id -> ofFinding.getOrDefault(id, Words.UNKNOWN))
                                .reduce(Words::and)
                                .orElse(Words.UNKNOWN)));
    }

    /** What the reader may see of a text that was written from one Finding, such as its statement. By its version. */
    public Map<UUID, Words> ofEach(long workspaceId, Collection<UUID> versions, QuoteAccess access) {
        var texts = new HashMap<UUID, List<UUID>>();
        versions.forEach(version -> texts.put(version, List.of(version)));
        return of(workspaceId, texts, access);
    }

    /** A Finding can name something of the reviewed work that only another answer quoted. */
    private void withTheirWork(
            long workspaceId, Map<UUID, List<Source>> sources, Map<UUID, Words> ofFinding, QuoteAccess access) {
        var work = new HashMap<UUID, Long>();
        sources.forEach((id, all) -> {
            if (Objects.requireNonNull(ofFinding.get(id)).open()) return;
            for (var source : all) {
                var item = source.item();
                if (!source.read() && item != null) work.put(id, item);
            }
        });
        if (work.isEmpty()) return;
        var opened = new HashMap<Long, List<String>>();
        findings.quoted(workspaceId, Set.copyOf(work.values()))
                .forEach((item, quotes) -> opened.put(
                        item,
                        quotes.stream()
                                .filter(quote -> access.mayQuote(item, quote.connection()))
                                .map(Read::quote)
                                .toList()));
        work.forEach((id, item) ->
                ofFinding.computeIfPresent(id, (_, words) -> words.alsoOpened(opened.getOrDefault(item, List.of()))));
    }

    /** Asks about every source, so one pass of the reader names all the work that the text needs. */
    private static Words words(List<Source> sources, QuoteAccess access) {
        boolean open = true;
        boolean known = true;
        var opened = new ArrayList<String>();
        var closed = new ArrayList<String>();
        for (var source : sources) {
            boolean mayOpen =
                    source.read() ? access.mayQuote(source.item(), source.connection()) : access.mayOpen(source.item());
            open &= mayOpen;
            known &= mayOpen || (source.read() && !source.lost());
            if (source.quote() != null) (mayOpen ? opened : closed).add(source.quote());
        }
        return new Words(open, known, List.copyOf(opened), List.copyOf(closed));
    }

    /**
     * @param open whether the reader may open every source
     * @param known whether the reader may open the work that the text is about, and {@code closed} misses no words
     * @param opened the quotes from sources that the reader may open
     * @param closed the quotes from the others, as far as they are known
     */
    @NamedInterface(name = "check", propagate = false)
    public record Words(boolean open, boolean known, List<String> opened, List<String> closed) {
        private static final Words UNKNOWN = new Words(false, false, List.of(), List.of());

        private Words and(Words other) {
            return new Words(
                    open && other.open, known && other.known, both(opened, other.opened), both(closed, other.closed));
        }

        private Words alsoOpened(List<String> quotes) {
            return new Words(open, known, both(opened, quotes), closed);
        }

        private static List<String> both(List<String> one, List<String> other) {
            return Stream.concat(one.stream(), other.stream()).toList();
        }

        /** The Markdown text without the quotes that the reader may not open. */
        public String shown(String text) {
            if (open) return text;
            return withoutLines(withoutQuotations(withoutCode(text.replace("\r\n", "\n"))));
        }

        /** Whether {@link #shown} leaves something of this text out. */
        public boolean hides(String text) {
            return !open && !shown(text).equals(text.replace("\r\n", "\n"));
        }

        private boolean mayStay(String quotation) {
            return isOpen(quotation) || (known && !repeatsClosed(quotation));
        }

        private boolean isOpen(String quotation) {
            return opened.stream().anyMatch(quote -> quote.contains(quotation.strip()));
        }

        /** A text can shorten or extend what it quotes, and change its first letter and its last mark. */
        private boolean repeatsClosed(String quotation) {
            var parts = LEFT_OUT.splitAsStream(quotation)
                    .map(Words::bare)
                    .filter(part -> !part.isEmpty())
                    .toList();
            return closed.stream().anyMatch(quote -> {
                var whole = bare(quote);
                var lines = Stream.concat(
                                Stream.of(whole),
                                quote.lines().map(Words::bare).filter(line -> line.length() >= SHORTEST_LINE))
                        .filter(line -> !line.isEmpty())
                        .toList();
                return parts.stream()
                        .anyMatch(
                                part -> contains(whole, part) || lines.stream().anyMatch(line -> contains(part, line)));
            });
        }

        private static String bare(String words) {
            var oneLine = words.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            return AROUND_WORDS.matcher(oneLine).replaceAll("");
        }

        /** Whether the text has these whole words, so that {@code id} is not found in {@code valid}. */
        private static boolean contains(String text, String words) {
            for (int at = text.indexOf(words); at >= 0; at = text.indexOf(words, at + 1)) {
                int end = at + words.length();
                if ((at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1)))
                        && (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)))) return true;
            }
            return false;
        }

        private String withoutCode(String text) {
            var cuts = new ArrayList<Cut>();
            MARKDOWN.parse(text).accept(new AbstractVisitor() {
                @Override
                public void visit(BlockQuote quote) {
                    cut(quote);
                }

                @Override
                public void visit(FencedCodeBlock code) {
                    cut(code);
                }

                @Override
                public void visit(IndentedCodeBlock code) {
                    cut(code);
                }

                @Override
                public void visit(Code code) {
                    if (!mayStay(code.getLiteral())) cut(code);
                }

                private void cut(Node node) {
                    var spans = node.getSourceSpans();
                    var last = spans.getLast();
                    cuts.add(new Cut(spans.getFirst().getInputIndex(), last.getInputIndex() + last.getLength()));
                }
            });
            var shown = new StringBuilder(text);
            cuts.stream()
                    .sorted(Comparator.comparingInt(Cut::from).reversed())
                    .forEach(cut -> shown.replace(cut.from(), cut.to(), HIDDEN));
            return shown.toString();
        }

        private String withoutQuotations(String text) {
            return QUOTED.matcher(text)
                    .replaceAll(match -> Matcher.quoteReplacement(
                            mayStay(match.group(1) != null ? match.group(1) : match.group(2))
                                    ? match.group()
                                    : HIDDEN));
        }

        /** A line of a closed source that the text repeats without any mark of a quote. */
        private String withoutLines(String text) {
            var lines = closed.stream()
                    .flatMap(String::lines)
                    .map(String::strip)
                    .filter(line -> line.length() >= SHORTEST_LINE && !isOpen(line))
                    .distinct()
                    .sorted(Comparator.comparingInt(String::length).reversed())
                    .toList();
            String shown = text;
            for (var line : lines) shown = shown.replace(line, HIDDEN);
            return shown;
        }

        private record Cut(int from, int to) {}
    }
}
