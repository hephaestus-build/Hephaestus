package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticeGuidanceRules;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import java.util.HashSet;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;

/** What the words of an entry may hold. A draft can be unfinished, but the editor already draws its pictures. */
public final class LearningTextRules {
    private static final Pattern WEB_LINK = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final Parser MARKDOWN = Parser.builder().build();

    private LearningTextRules() {}

    public static void checkDraft(LearningContentDTO content) {
        var names = new HashSet<String>();
        for (var picture : content.pictures()) {
            if (!names.add(picture.fileName()))
                throw new InvalidInputException("Two pictures have the name " + picture.fileName() + ". Rename one.");
            PracticeGuidanceRules.validateSvg("The picture " + picture.fileName(), picture.svg());
        }
    }

    public static void checkPublished(LearningKind kind, LearningContentDTO content) {
        checkDraft(content);
        if (content.summary().isBlank())
            throw new InvalidInputException("Write the summary. People read it in the list.");
        var page = content.page();
        if (page == null) {
            if (kind != LearningKind.COMPETENCY)
                throw new InvalidInputException("Write the page. People open it to learn the practice.");
            if (!content.pictures().isEmpty())
                throw new InvalidInputException("There is no page to show the pictures. Write it, or remove them.");
            return;
        }
        var left = new HashSet<String>();
        content.pictures().forEach(picture -> left.add(picture.fileName()));
        var own = new HashSet<>(left);
        MARKDOWN.parse(page).accept(new AbstractVisitor() {
            @Override
            public void visit(Image image) {
                String name = image.getDestination();
                if (!own.contains(name))
                    throw new InvalidInputException("The page shows the picture “" + name
                            + "”, but it has no such picture. Add it, or remove it from the page.");
                String description = description(image);
                if (description.isEmpty())
                    throw new InvalidInputException("Describe the picture " + name
                            + " for people who cannot see it. Write the description between the brackets.");
                if (description.length() > PracticeGuidanceRules.MAX_ALT_LENGTH)
                    throw new InvalidInputException("Shorten the description of the picture " + name + " to "
                            + PracticeGuidanceRules.MAX_ALT_LENGTH + " characters or fewer.");
                left.remove(name);
            }

            @Override
            public void visit(Link link) {
                if (!WEB_LINK.matcher(link.getDestination()).matches())
                    throw new InvalidInputException("The page links to “" + link.getDestination()
                            + "”. Link only to web pages, with addresses that start with https:// or http://.");
                visitChildren(link);
            }

            @Override
            public void visit(HtmlBlock block) {
                refuseHtml();
            }

            @Override
            public void visit(HtmlInline inline) {
                refuseHtml();
            }
        });
        if (!left.isEmpty())
            throw new InvalidInputException("The page never shows the picture "
                    + left.stream().sorted().findFirst().orElseThrow() + ". Show it, or remove it.");
    }

    private static void refuseHtml() {
        throw new InvalidInputException("The page uses HTML. Write it in Markdown only.");
    }

    private static String description(Image image) {
        var words = new StringBuilder();
        image.accept(new AbstractVisitor() {
            @Override
            public void visit(Text text) {
                words.append(text.getLiteral());
            }

            @Override
            public void visit(Code code) {
                words.append(code.getLiteral());
            }
        });
        return words.toString().strip();
    }
}
