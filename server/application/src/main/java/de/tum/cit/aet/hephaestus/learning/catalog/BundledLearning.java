package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.LearningFiles;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The competencies and practices that this release brings: {@code learning/catalog.yaml} names them, and each practice
 * has its folder. A mistake in these files stops the start.
 */
@Component
public class BundledLearning {
    private static final String ROOT = "learning/";
    private static final String INDEX = ROOT + "catalog.yaml";
    private static final String PRACTICES = ROOT + "practices/";
    private static final Pattern KEY = Pattern.compile("(?=.{3,64}\\z)[a-z0-9]+(?:-[a-z0-9]+)*");

    public record Entry(LearningKind kind, CatalogContentDTO content) {}

    private final Map<String, Entry> entries;

    @Autowired
    public BundledLearning() {
        this(index(), folders());
    }

    BundledLearning(JsonNode index, Map<String, Map<String, String>> folders) {
        entries = read(index, folders);
    }

    /** By key: the competencies in their order, then the practices. */
    public Map<String, Entry> entries() {
        return entries;
    }

    private static Map<String, Entry> read(JsonNode index, Map<String, Map<String, String>> folders) {
        var entries = new LinkedHashMap<String, Entry>();
        var named = new HashSet<String>();
        for (var competency : list(index, "competencies")) {
            var key = key(competency);
            var material = new ArrayList<String>();
            for (var practice : list(competency, "material")) {
                var explains = key(practice);
                if (!folders.containsKey(explains))
                    throw refused(key + " names " + explains + ", which has no folder.");
                if (material.contains(explains)) throw refused(key + " names " + explains + " twice.");
                material.add(explains);
            }
            named.addAll(material);
            var text = new LearningContentDTO(
                    text(competency, "name", LearningContentDTO.MAX_NAME),
                    text(competency, "summary", LearningContentDTO.MAX_SUMMARY),
                    null,
                    List.of());
            var content =
                    new CatalogContentDTO(text, text(competency, "icon", 64), text(competency, "color", 32), material);
            if (entries.put(key, new Entry(LearningKind.COMPETENCY, content)) != null)
                throw refused(key + " stands there twice.");
        }
        folders.forEach((key, files) -> {
            if (!named.contains(key)) throw refused("No competency names the folder " + key + ".");
            try {
                var content = new CatalogContentDTO(LearningFiles.read(files), null, null, List.of());
                if (entries.put(key, new Entry(LearningKind.PRACTICE, content)) != null)
                    throw refused("A competency and a practice have the key " + key + ".");
            } catch (InvalidInputException failure) {
                throw new IllegalArgumentException(PRACTICES + key + ": " + failure.getMessage(), failure);
            }
        });
        return Collections.unmodifiableMap(entries);
    }

    private static JsonNode list(JsonNode node, String field) {
        var list = node.path(field);
        if (!list.isArray() || list.isEmpty()) throw refused(field + " must be a list with entries.");
        return list;
    }

    private static String key(JsonNode node) {
        var key = text(node, "key", 64);
        if (!KEY.matcher(key).matches()) throw refused(key + " is not a key.");
        return key;
    }

    private static String text(JsonNode node, String field, int longest) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank()) throw refused("An entry has no text for " + field + ".");
        if (value.asString().length() > longest)
            throw refused("“" + value.asString() + "” is longer than " + longest + " characters.");
        return value.asString();
    }

    private static IllegalArgumentException refused(String reason) {
        return new IllegalArgumentException(INDEX + ": " + reason);
    }

    private static JsonNode index() {
        try (var input = new ClassPathResource(INDEX).getInputStream()) {
            return YAMLMapper.builder().build().readTree(input);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read " + INDEX, failure);
        }
    }

    /** Spring lists the files of a nested Boot JAR as well as those of an unpacked class path. */
    private static Map<String, Map<String, String>> folders() {
        var folders = new TreeMap<String, Map<String, String>>();
        try {
            for (var file :
                    new PathMatchingResourcePatternResolver().getResources("classpath*:" + PRACTICES + "**/*")) {
                var url = file.getURL().toExternalForm();
                if (url.endsWith("/") || !file.isReadable()) continue;
                var path = url.substring(url.lastIndexOf("/" + PRACTICES) + PRACTICES.length() + 1);
                int split = path.indexOf('/');
                if (split < 0) throw new IllegalArgumentException(PRACTICES + path + " lies in no folder.");
                folders.computeIfAbsent(path.substring(0, split), _ -> new TreeMap<>())
                        .put(path.substring(split + 1), file.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read " + PRACTICES, failure);
        }
        return folders;
    }
}
