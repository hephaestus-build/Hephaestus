package de.tum.cit.aet.hephaestus.learning;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Inline SVG runs with page privileges, so a picture can only draw shapes and text. */
public final class PictureRules {

    public static final int MAX_SVG_BYTES = 64 * 1024;
    public static final int MAX_ALT_LENGTH = 300;

    private static final String SVG_NAMESPACE = "http://www.w3.org/2000/svg";

    private static final List<String> ELEMENTS = List.of(
            "svg",
            "g",
            "path",
            "rect",
            "circle",
            "ellipse",
            "line",
            "polyline",
            "polygon",
            "text",
            "tspan",
            "title",
            "desc");

    private static final Set<String> ATTRIBUTES = Set.of(
            "viewBox",
            "width",
            "height",
            "preserveAspectRatio",
            "version",
            "x",
            "y",
            "x1",
            "y1",
            "x2",
            "y2",
            "cx",
            "cy",
            "r",
            "rx",
            "ry",
            "d",
            "points",
            "dx",
            "dy",
            "transform",
            "class",
            "fill",
            "fill-rule",
            "fill-opacity",
            "clip-rule",
            "stroke",
            "stroke-width",
            "stroke-linecap",
            "stroke-linejoin",
            "stroke-miterlimit",
            "stroke-dasharray",
            "stroke-dashoffset",
            "stroke-opacity",
            "opacity",
            "font-size",
            "font-weight",
            "font-style",
            "text-anchor",
            "dominant-baseline",
            "letter-spacing",
            "vector-effect",
            "role",
            "aria-hidden",
            "focusable");

    // CSS backslash escapes can hide url() from validation; drawing values need no escapes, quotes, colon, or
    // semicolon.
    private static final Pattern PLAIN_VALUE = Pattern.compile("[\\w\\s#.,%+()/-]*");

    // The visual is drawn inside the app's page, so any other class name would pick up the app's own styles.
    private static final Pattern THEME_CLASS = Pattern.compile("pv-[a-z0-9-]+");
    private static final Pattern CLASS_SEPARATOR = Pattern.compile("\\s+");

    private PictureRules() {}

    public static void validateSvg(String subject, String svg) {
        if (svg.getBytes(StandardCharsets.UTF_8).length > MAX_SVG_BYTES) {
            throw new InvalidInputException(
                    subject + " is larger than " + MAX_SVG_BYTES / 1024 + " KB. Simplify the drawing.");
        }
        Document document = parse(subject, svg);
        Element root = document.getDocumentElement();
        if (!SVG_NAMESPACE.equals(root.getNamespaceURI()) || !"svg".equals(root.getLocalName())) {
            throw new InvalidInputException(subject
                    + " is not an SVG. Start it with <svg"
                    + " xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"…\">.");
        }
        if (!root.hasAttribute("viewBox")) {
            throw new InvalidInputException(subject + " has no viewBox. Add one, for example viewBox=\"0 0 640 320\".");
        }
        for (Node child = document.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!(child instanceof Element)) {
                checkNonElement(subject, child);
            }
        }
        check(subject, root);
    }

    private static void check(String subject, Element element) {
        if (!SVG_NAMESPACE.equals(element.getNamespaceURI()) || !ELEMENTS.contains(element.getLocalName())) {
            throw new InvalidInputException(subject
                    + " uses <"
                    + element.getTagName()
                    + ">. A picture can only draw shapes and text: "
                    + String.join(", ", ELEMENTS)
                    + ".");
        }
        NamedNodeMap attributes = element.getAttributes();
        for (int index = 0; index < attributes.getLength(); index++) {
            Attr attribute = (Attr) attributes.item(index);
            String namespace = attribute.getNamespaceURI();
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(namespace)) {
                // A namespace declaration: the parser has already placed every element by it.
                continue;
            }
            boolean allowed = namespace == null
                    ? ATTRIBUTES.contains(attribute.getLocalName())
                    : XMLConstants.XML_NS_URI.equals(namespace) && "space".equals(attribute.getLocalName());
            if (!allowed) {
                throw new InvalidInputException(subject
                        + " uses the attribute “"
                        + attribute.getName()
                        + "”. Remove it. Color shapes with the pv-* classes, and use no"
                        + " links, ids or styles.");
            }
            String value = attribute.getValue();
            if (value.toLowerCase(Locale.ROOT).contains("url(")) {
                throw new InvalidInputException(subject
                        + " refers to something outside itself in “"
                        + attribute.getName()
                        + "”. Use plain numbers, colors or the pv-* classes.");
            }
            if (!PLAIN_VALUE.matcher(value).matches()) {
                throw new InvalidInputException(subject
                        + " uses a character Hephaestus does not accept in “"
                        + attribute.getName()
                        + "”. Use only letters, digits, spaces and # . , % + ( ) / - _.");
            }
            if (namespace == null && "class".equals(attribute.getLocalName())) {
                // Name by name: one pattern over the whole list backtracks on long runs of spaces and recurses
                // once per name.
                var other = CLASS_SEPARATOR
                        .splitAsStream(value.strip())
                        .filter(name ->
                                !name.isEmpty() && !THEME_CLASS.matcher(name).matches())
                        .findFirst();
                if (other.isPresent()) {
                    throw new InvalidInputException(
                            subject + " uses the class “" + other.get() + "”. Use only the pv-* classes.");
                }
            }
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element nested) {
                check(subject, nested);
            } else {
                checkNonElement(subject, child);
            }
        }
    }

    // Reject ambiguous comment markup that XML and HTML parsers could interpret differently.
    private static void checkNonElement(String subject, Node node) {
        boolean plain = node.getNodeType() == Node.TEXT_NODE
                || (node.getNodeType() == Node.COMMENT_NODE
                        && !node.getNodeValue().contains("<")
                        && !node.getNodeValue().contains(">"));
        if (!plain) {
            throw new InvalidInputException(
                    subject + " contains markup a picture cannot use. Keep only shapes, text and" + " plain comments.");
        }
    }

    private static Document parse(String subject, String svg) {
        try {
            DocumentBuilder builder = factory().newDocumentBuilder();
            // Silent: a malformed file is answered once, below, not also written to stderr.
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(new InputSource(new StringReader(svg)));
        } catch (SAXException | IOException exception) {
            throw new InvalidInputException(
                    subject + " is not valid SVG markup. Export it again from your drawing tool.", exception);
        } catch (ParserConfigurationException exception) {
            throw new IllegalStateException("the XML parser cannot be configured safely", exception);
        }
    }

    // Disable DOCTYPE and XInclude so untrusted visuals cannot access files or the network.
    private static DocumentBuilderFactory factory() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setXIncludeAware(false);
        return factory;
    }
}
