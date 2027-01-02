package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingQuotesRepository.Source;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
 * The rule of {@link CheckReaders} for the quotes inside a stored text that was written from Findings, such as
 * feedback. A stored text does not name the source of each quote. So when one source of its Findings is closed to the
 * reader, every quoted block goes, and each shorter quote that no open source contains. The prose stays: it is for the
 * reader, whatever their tool access is.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
public class QuotesInText {
    static final String HIDDEN = "[This quote is hidden because you can’t open its source now.]";

    /** A shorter line, such as a closing bracket, is also in prose that quotes nothing. */
    private static final int SHORTEST_LINE = 8;

    private static final Parser MARKDOWN = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();
    private static final Pattern QUOTED = Pattern.compile("“([^“”\\n]+)”|\"([^\"\\n]+)\"");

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
        var ofFinding = findings.sources(workspaceId, ids).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> words(entry.getValue(), access)));
        return texts.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        text -> text.getValue().stream()
                                .map(id -> ofFinding.getOrDefault(id, Words.UNKNOWN))
                                .reduce(Words::and)
                                .orElse(Words.UNKNOWN)));
    }

    /** Asks about every source, so one pass of the reader names all the work that the text needs. */
    private static Words words(List<Source> sources, QuoteAccess access) {
        boolean open = true;
        var opened = new ArrayList<String>();
        var closed = new ArrayList<String>();
        for (var source : sources) {
            boolean mayOpen =
                    source.read() ? access.mayQuote(source.item(), source.connection()) : access.mayOpen(source.item());
            open &= mayOpen;
            if (source.quote() != null) (mayOpen ? opened : closed).add(source.quote());
        }
        return new Words(open, List.copyOf(opened), List.copyOf(closed));
    }

    /**
     * @param open whether the reader may open every source
     * @param opened the quotes from sources that the reader may open
     * @param closed the quotes from the others, as far as they are known
     */
    @NamedInterface(name = "check", propagate = false)
    public record Words(boolean open, List<String> opened, List<String> closed) {
        private static final Words UNKNOWN = new Words(false, List.of(), List.of());

        private Words and(Words other) {
            return new Words(open && other.open, both(opened, other.opened), both(closed, other.closed));
        }

        private static List<String> both(List<String> one, List<String> other) {
            return Stream.concat(one.stream(), other.stream()).toList();
        }

        /** The Markdown text without the quotes that the reader may not open. */
        public String shown(String text) {
            if (open) return text;
            return withoutLines(withoutQuotations(withoutCode(text.replace("\r\n", "\n"))));
        }

        /** A text can shorten or change what it quotes, so only the words of an open source prove a quotation. */
        private boolean isOpen(String quotation) {
            return opened.stream().anyMatch(quote -> quote.contains(quotation.strip()));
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
                    if (!isOpen(code.getLiteral())) cut(code);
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
                            isOpen(match.group(1) != null ? match.group(1) : match.group(2)) ? match.group() : HIDDEN));
        }

        /** A line of a closed source that the text repeats without any mark of a quote. */
        private String withoutLines(String text) {
            var lines = closed.stream()
                    .flatMap(String::lines)
                    .map(String::strip)
                    .filter(line -> line.length() >= SHORTEST_LINE)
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
