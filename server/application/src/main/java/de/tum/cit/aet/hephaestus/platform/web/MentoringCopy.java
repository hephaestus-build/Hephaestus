package de.tum.cit.aet.hephaestus.platform.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Renders English fallback text at the server and provider boundaries. */
public final class MentoringCopy {

    private static final Map<String, String> ENGLISH = catalog("en");

    private MentoringCopy() {}

    public static LabelDTO label(String code) {
        return new LabelDTO(code, null, text(code));
    }

    /** A stage code that this build does not know reads as the generic progress label. */
    public static LabelDTO progressLabel(String stage) {
        return label(
                stage.startsWith("conversation.stage.") && ENGLISH.containsKey(stage)
                        ? stage
                        : "conversation.stage.unknown");
    }

    public static String text(String code) {
        String copy = ENGLISH.get(code);
        if (copy == null) throw new IllegalArgumentException("Unknown mentoring copy code: " + code);
        return copy;
    }

    public static String code(String prefix, Enum<?> value) {
        return prefix + value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static Map<String, String> catalog(String language) {
        try (var input = new ClassPathResource("copy/mentoring." + language + ".json").getInputStream()) {
            return Map.copyOf(JsonMapper.shared().readValue(input, new TypeReference<Map<String, String>>() {}));
        } catch (IOException error) {
            throw new UncheckedIOException("Could not load the mentoring copy catalog", error);
        }
    }
}
