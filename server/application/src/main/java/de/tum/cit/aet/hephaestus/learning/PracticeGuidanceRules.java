package de.tum.cit.aet.hephaestus.learning;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

// Guides may link only to web pages.
public final class PracticeGuidanceRules {

    public static final int MAX_GUIDE_LENGTH = 12_000;
    public static final int MAX_FIGURES = 4;

    private static final Pattern FIGURE_NAME = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    public static final Pattern FIGURE_SOURCE = Pattern.compile("figures/(" + FIGURE_NAME.pattern() + ")\\.svg");
    private static final Pattern WEB_LINK = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);

    private static final Parser MARKDOWN = Parser.builder()
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();

    private PracticeGuidanceRules() {}

    public static void validateVisual(String svg, String alt) {
        PictureRules.validateSvg("The visual", svg);
        if (alt.isEmpty()) {
            throw new InvalidInputException(
                    "Describe what the visual shows, for people who cannot see it. Add a" + " description.");
        }
        if (alt.length() > PictureRules.MAX_ALT_LENGTH) {
            throw new InvalidInputException(
                    "Shorten the visual's description to " + PictureRules.MAX_ALT_LENGTH + " characters or fewer.");
        }
    }

    public static void validateGuide(String text, Map<String, String> figures) {
        if (text.isBlank()) {
            throw new InvalidInputException("Write the guide, or remove it.");
        }
        if (text.length() > MAX_GUIDE_LENGTH) {
            throw new InvalidInputException("Shorten the guide to " + MAX_GUIDE_LENGTH + " characters or fewer.");
        }
        if (figures.size() > MAX_FIGURES) {
            throw new InvalidInputException("A guide shows at most " + MAX_FIGURES + " figures. Remove one.");
        }
        Markdown markdown = Markdown.parse(text);
        if (markdown.html) {
            throw new InvalidInputException("The guide uses HTML. Write it in Markdown only.");
        }
        for (String destination : markdown.links) {
            if (!WEB_LINK.matcher(destination).matches()) {
                throw new InvalidInputException("The guide links to “"
                        + destination
                        + "”. Link only to web pages, with addresses that start with"
                        + " https:// or http://.");
            }
        }
        Set<String> shown = new HashSet<>();
        for (Image image : markdown.images) {
            Matcher figure = FIGURE_SOURCE.matcher(image.getDestination());
            if (!figure.matches()) {
                throw new InvalidInputException("The guide shows the image “"
                        + image.getDestination()
                        + "”. A guide shows only its own figures. Add the picture as a"
                        + " figure, then show it with ![description](figures/name.svg).");
            }
            String name = figure.group(1);
            if (!figures.containsKey(name)) {
                throw new InvalidInputException(
                        "The guide shows the figure “" + name + "”, but it has no such figure. Add it.");
            }
            if (alt(image).isBlank()) {
                throw new InvalidInputException("Describe the figure “"
                        + name
                        + "” for people who cannot see it. Write the description between"
                        + " the brackets.");
            }
            shown.add(name);
        }
        for (Map.Entry<String, String> figure : figures.entrySet()) {
            if (!FIGURE_NAME.matcher(figure.getKey()).matches()) {
                throw new InvalidInputException("Name the figure “"
                        + figure.getKey()
                        + "” with lowercase letters, digits and single hyphens, for example"
                        + " split-order.");
            }
            if (!shown.contains(figure.getKey())) {
                throw new InvalidInputException(
                        "The guide never shows the figure “" + figure.getKey() + "”. Show it, or remove it.");
            }
            PictureRules.validateSvg("The figure “" + figure.getKey() + "”", figure.getValue());
        }
    }

    /** The names of the figures the Markdown shows. */
    public static Set<String> figureNames(String markdown) {
        Set<String> names = new TreeSet<>();
        for (Image image : Markdown.parse(markdown).images) {
            Matcher figure = FIGURE_SOURCE.matcher(image.getDestination());
            if (figure.matches()) {
                names.add(figure.group(1));
            }
        }
        return names;
    }

    /**
     * The guide for a reader without pictures: every image becomes "(Figure: description)", so a
     * text-only reader such as Hephaestus learns what each figure shows.
     */
    public static String describeFigures(String markdown) {
        StringBuilder described = new StringBuilder(markdown);
        for (Image image : Markdown.parse(markdown).images.reversed()) {
            List<SourceSpan> spans = image.getSourceSpans();
            SourceSpan last = spans.getLast();
            described.replace(
                    spans.getFirst().getInputIndex(),
                    last.getInputIndex() + last.getLength(),
                    "(Figure: " + alt(image) + ")");
        }
        return described.toString();
    }

    /** The images, link targets and raw HTML of one Markdown text, as CommonMark parses it. */
    private static final class Markdown extends AbstractVisitor {
        private final List<Image> images = new ArrayList<>();
        private final List<String> links = new ArrayList<>();
        private boolean html;

        static Markdown parse(String markdown) {
            Markdown parsed = new Markdown();
            MARKDOWN.parse(markdown).accept(parsed);
            return parsed;
        }

        @Override
        public void visit(Image image) {
            images.add(image);
            visitChildren(image);
        }

        @Override
        public void visit(Link link) {
            links.add(link.getDestination());
            visitChildren(link);
        }

        @Override
        public void visit(HtmlBlock block) {
            html = true;
        }

        @Override
        public void visit(HtmlInline inline) {
            html = true;
        }
    }

    private static String alt(Image image) {
        StringBuilder alt = new StringBuilder();
        image.accept(new AbstractVisitor() {
            @Override
            public void visit(Text text) {
                alt.append(text.getLiteral());
            }

            @Override
            public void visit(Code code) {
                alt.append(code.getLiteral());
            }
        });
        return alt.toString().strip();
    }
}
