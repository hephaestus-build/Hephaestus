package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.snakeyaml.engine.v2.api.LoadSettings;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * A practice as a folder: {@code practice.md} holds the name and the summary above the page, and the pictures lie next
 * to it.
 */
public final class LearningFiles {
    public static final String PRACTICE = "practice.md";

    private static final Pattern HEAD =
            Pattern.compile("\\A---\\R(.*?)\\R---[ \\t]*(?:\\R|\\z)(.*)\\z", Pattern.DOTALL);
    private static final Pattern PICTURE = Pattern.compile("[a-z0-9-]{1,124}\\.svg");
    private static final Set<String> KEYS = Set.of("name", "summary");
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

    /** Reads a folder as a text that could be published, or says what stops it. */
    public static LearningContentDTO read(Map<String, String> files) {
        var text = files.get(PRACTICE);
        if (text == null) throw new InvalidInputException("The folder has no " + PRACTICE + ".");
        var parts = HEAD.matcher(text);
        if (text.length() > MAX_LENGTH || !parts.matches())
            throw new InvalidInputException(
                    PRACTICE + " must start with its name and summary between two lines of three dashes.");
        JsonNode head;
        try {
            head = YAML.readTree(parts.group(1));
        } catch (JacksonException failure) {
            throw new InvalidInputException("The head of " + PRACTICE + " is not valid YAML.", failure);
        }
        if (!head.isObject() || !KEYS.containsAll(head.propertyNames()))
            throw new InvalidInputException("The head of " + PRACTICE + " holds only name and summary.");
        var pictures = new ArrayList<LearningPictureDTO>();
        files.forEach((name, content) -> {
            if (name.equals(PRACTICE)) return;
            if (!PICTURE.matcher(name).matches())
                throw new InvalidInputException("The folder holds " + name + ". It takes only " + PRACTICE
                        + " and pictures with lowercase names that end in .svg.");
            pictures.add(new LearningPictureDTO(name, content));
        });
        var page = parts.group(2).strip();
        if (page.length() > LearningContentDTO.MAX_PAGE)
            throw new InvalidInputException("Shorten the page to " + LearningContentDTO.MAX_PAGE + " characters.");
        if (pictures.size() > LearningContentDTO.MAX_PICTURES)
            throw new InvalidInputException(
                    "A page has at most " + LearningContentDTO.MAX_PICTURES + " pictures. Remove some.");
        var content = new LearningContentDTO(
                field(head, "name", LearningContentDTO.MAX_NAME),
                field(head, "summary", LearningContentDTO.MAX_SUMMARY),
                page,
                pictures);
        LearningTextRules.checkPublished(LearningKind.PRACTICE, content);
        return content;
    }

    private static String field(JsonNode head, String name, int longest) {
        var value = head.path(name);
        if (!value.isString() || value.asString().isBlank())
            throw new InvalidInputException("The head of " + PRACTICE + " needs a text for " + name + ".");
        var text = value.asString().strip();
        if (text.length() > longest)
            throw new InvalidInputException("Shorten the " + name + " to " + longest + " characters or fewer.");
        return text;
    }
}
