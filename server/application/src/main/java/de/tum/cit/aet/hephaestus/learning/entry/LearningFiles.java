package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.snakeyaml.engine.v2.api.LoadSettings;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * An activity or a resource as a folder: one Markdown file with its type as its name holds the short fields above the
 * page, and the pictures lie next to it.
 */
public final class LearningFiles {
    private static final Pattern HEAD =
            Pattern.compile("\\A---\\R(.*?)\\R---[ \\t]*(?:\\R|\\z)(.*)\\z", Pattern.DOTALL);
    private static final Pattern PICTURE = Pattern.compile("[a-z0-9-]{1,124}\\.svg");
    private static final List<String> TEXTS = List.of("name", "summary");
    private static final int MAX_LENGTH = 64 * 1024;
    private static final YAMLMapper YAML = YAMLMapper.builder(YAMLFactory.builder()
                    .loadSettings(LoadSettings.builder()
                            .setAllowDuplicateKeys(false)
                            .setMaxAliasesForCollections(0)
                            .setCodePointLimit(MAX_LENGTH)
                            .build())
                    .build())
            .build();

    private LearningFiles() {}

    /** The file that holds an entry of this type. */
    public static String fileName(LearningType type) {
        return type.name().toLowerCase(Locale.ROOT) + ".md";
    }

    /** Reads a folder as a text that could be published, or says what stops it. */
    public static LearningContentDTO read(LearningType type, Map<String, String> files) {
        var file = fileName(type);
        var text = files.get(file);
        if (text == null) throw new InvalidInputException("The folder has no " + file + ".");
        var parts = HEAD.matcher(text);
        if (text.length() > MAX_LENGTH || !parts.matches())
            throw new InvalidInputException(
                    file + " must start with its name and summary between two lines of three dashes.");
        JsonNode head;
        try {
            head = YAML.readTree(parts.group(1));
        } catch (JacksonException failure) {
            throw new InvalidInputException("The head of " + file + " is not valid YAML.", failure);
        }
        var keys = new LinkedHashSet<>(TEXTS);
        if (type == LearningType.ACTIVITY) keys.addAll(List.of("done-when", "minutes"));
        else if (type != LearningType.PRACTICE) keys.add("web-address");
        if (!head.isObject() || !keys.containsAll(head.propertyNames()))
            throw new InvalidInputException("The head of " + file + " holds only " + String.join(", ", keys) + ".");
        var pictures = new ArrayList<LearningPictureDTO>();
        files.forEach((name, content) -> {
            if (name.equals(file)) return;
            if (!PICTURE.matcher(name).matches())
                throw new InvalidInputException("The folder holds " + name + ". It takes only " + file
                        + " and pictures with lowercase names that end in .svg.");
            pictures.add(new LearningPictureDTO(name, content));
        });
        var page = parts.group(2).strip();
        if (page.length() > LearningContentDTO.MAX_PAGE)
            throw new InvalidInputException("Shorten the page to " + LearningContentDTO.MAX_PAGE + " characters.");
        if (pictures.size() > LearningContentDTO.MAX_PICTURES)
            throw new InvalidInputException(
                    "A page has at most " + LearningContentDTO.MAX_PICTURES + " pictures. Remove some.");
        var address =
                head.has("web-address") ? field(file, head, "web-address", LearningContentDTO.MAX_WEB_ADDRESS) : null;
        var content = new LearningContentDTO(
                field(file, head, "name", LearningContentDTO.MAX_NAME),
                field(file, head, "summary", LearningContentDTO.MAX_SUMMARY),
                page,
                pictures,
                type == LearningType.ACTIVITY ? field(file, head, "done-when", LearningContentDTO.MAX_DONE_WHEN) : null,
                minutes(file, head),
                type == LearningType.ACTIVITY ? null : address == null ? LearningSource.PAGE : LearningSource.WEB,
                address,
                null);
        LearningTextRules.checkPublished(type, content);
        return content;
    }

    private static @Nullable Integer minutes(String file, JsonNode head) {
        if (!head.has("minutes")) return null;
        var value = head.path("minutes");
        if (!value.isInt() || value.asInt() < 1 || value.asInt() > LearningContentDTO.MAX_MINUTES)
            throw new InvalidInputException(
                    "The head of " + file + " needs minutes from 1 to " + LearningContentDTO.MAX_MINUTES + ".");
        return value.asInt();
    }

    private static String field(String file, JsonNode head, String name, int longest) {
        var value = head.path(name);
        if (!value.isString() || value.asString().isBlank())
            throw new InvalidInputException("The head of " + file + " needs a text for " + name + ".");
        var text = value.asString().strip();
        if (text.length() > longest)
            throw new InvalidInputException("Shorten the " + name + " to " + longest + " characters or fewer.");
        return text;
    }
}
