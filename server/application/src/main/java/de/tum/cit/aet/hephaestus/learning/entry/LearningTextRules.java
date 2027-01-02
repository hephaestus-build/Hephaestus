package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.PictureRules;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.nio.charset.StandardCharsets;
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
    private static final int MAX_PART_KEY = 1024;
    /** The server never fetches it. A browser opens it. */
    private static final Pattern WEB_ADDRESS = Pattern.compile("https://[^\\s/?#@]+(?:[/?#]\\S*)?");

    private static final Pattern WEB_LINK = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final Parser MARKDOWN = Parser.builder().build();

    private LearningTextRules() {}

    public static void checkDraft(LearningType type, LearningContentDTO content) {
        checkFields(type, content);
        var names = new HashSet<String>();
        for (var picture : content.pictures()) {
            if (!names.add(picture.fileName()))
                throw new InvalidInputException("Two pictures have the name " + picture.fileName() + ". Rename one.");
            PictureRules.validateSvg("The picture " + picture.fileName(), picture.svg());
        }
    }

    /** Only the fields that an entry of this type has, and for a resource only those of its source. */
    private static void checkFields(LearningType type, LearningContentDTO content) {
        if (type != LearningType.ACTIVITY && (content.doneWhen() != null || content.minutes() != null))
            throw new InvalidInputException("Only an activity says when it is done and how many minutes it takes.");
        var source = content.source();
        var address = content.webAddress();
        var place = content.place();
        if (type.kind() != LearningKind.RESOURCE) {
            if (source != null || address != null || place != null)
                throw new InvalidInputException("Only a resource has a source.");
            return;
        }
        if (source == null) throw new InvalidInputException("Say where the words of the resource are.");
        if (type == LearningType.PRACTICE && source != LearningSource.PAGE)
            throw new InvalidInputException(
                    "Write a practice here. Something that is elsewhere is a guide or an example.");
        if ((source != LearningSource.PAGE
                        && (content.page() != null || !content.pictures().isEmpty()))
                || (source != LearningSource.WEB && address != null)
                || (source != LearningSource.ITEM && place != null))
            throw new InvalidInputException(
                    "A resource has one source: a page here, a web address, or a place in your work.");
        if (address != null && !WEB_ADDRESS.matcher(address).matches())
            throw new InvalidInputException("Write a web address that starts with https://.");
        if (place == null) return;
        var part = place.partKey();
        if (part != null && place.partType() == null)
            throw new InvalidInputException("Say what kind of part it is, such as a file or a heading.");
        if (part != null && part.getBytes(StandardCharsets.UTF_8).length > MAX_PART_KEY)
            throw new InvalidInputException("The name of this part is too long. Link to the whole item.");
    }

    public static void checkPublished(LearningType type, LearningContentDTO content) {
        checkDraft(type, content);
        if (content.summary().isBlank())
            throw new InvalidInputException("Write the summary. People read it in the list.");
        if (type == LearningType.ACTIVITY && content.doneWhen() == null)
            throw new InvalidInputException("Write how someone notices that the activity worked.");
        if (content.source() == LearningSource.WEB && content.webAddress() == null)
            throw new InvalidInputException("Write the web address.");
        if (content.source() == LearningSource.ITEM && content.place() == null)
            throw new InvalidInputException("Choose the item, or give the resource another source.");
        var page = content.page();
        if (page == null) {
            if (content.source() == LearningSource.PAGE)
                throw new InvalidInputException("Write the page. People open the resource to read it.");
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
                if (description.length() > PictureRules.MAX_ALT_LENGTH)
                    throw new InvalidInputException("Shorten the description of the picture " + name + " to "
                            + PictureRules.MAX_ALT_LENGTH + " characters or fewer.");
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
