package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningFiles;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The entries that this release brings. {@code learning/catalog.yaml} holds the outcomes and says what helps with what,
 * and each activity and resource has its folder. A mistake in these files stops the start.
 */
@Component
public class BundledLearning {
    private static final String ROOT = "learning/";
    private static final String INDEX = ROOT + "catalog.yaml";
    private static final Pattern KEY = Pattern.compile("(?=.{3,64}\\z)[a-z0-9]+(?:-[a-z0-9]+)*");

    /** The types that an entry has because of the folder in which it lies and the file that it holds. */
    private static final Map<String, List<LearningType>> FOLDERS = Map.of(
            "activities", List.of(LearningType.ACTIVITY),
            "resources", List.of(LearningType.PRACTICE, LearningType.GUIDE, LearningType.EXAMPLE, LearningType.CASE));

    public record Entry(LearningType type, CatalogContentDTO content) {}

    private final Map<String, Entry> entries;

    @Autowired
    public BundledLearning() {
        this(index(), folders());
    }

    /** @param folders the files of an entry by their name, by the path of its folder, such as {@code resources/small-changes} */
    BundledLearning(JsonNode index, Map<String, Map<String, String>> folders) {
        entries = read(index, folders);
    }

    /** By key: the outcomes in their order, then the activities and resources. */
    public Map<String, Entry> entries() {
        return entries;
    }

    private static Map<String, Entry> read(JsonNode index, Map<String, Map<String, String>> folders) {
        var helpers = new HashMap<String, List<String>>();
        var others = index.path("helped-by");
        for (var key : others.propertyNames()) helpers.put(key, keys(others, key));
        var entries = new LinkedHashMap<String, Entry>();
        for (var outcome : list(index, "outcomes")) {
            var key = key(text(outcome, "key", 64));
            var type = outcomeType(text(outcome, "type", 32));
            boolean look = type == LearningType.COMPETENCY;
            if (!look && (outcome.has("icon") || outcome.has("color")))
                throw refused(key + " is no competency, so it has no icon and no color.");
            var words = new LearningContentDTO(
                    text(outcome, "name", LearningContentDTO.MAX_NAME),
                    text(outcome, "summary", LearningContentDTO.MAX_SUMMARY),
                    null,
                    List.of(),
                    null,
                    null,
                    null,
                    null,
                    null);
            add(
                    entries,
                    key,
                    type,
                    new CatalogContentDTO(
                            words,
                            look ? text(outcome, "icon", 64) : null,
                            look ? text(outcome, "color", 32) : null,
                            outcome.has("helped-by") ? keys(outcome, "helped-by") : List.of()));
        }
        folders.forEach((path, files) -> {
            int split = path.indexOf('/');
            var key = key(path.substring(split + 1));
            var type = Objects.requireNonNull(FOLDERS.get(path.substring(0, split))).stream()
                    .filter(one -> files.containsKey(LearningFiles.fileName(one)))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(ROOT + path + " holds no entry."));
            try {
                var content = LearningFiles.read(type, files);
                add(
                        entries,
                        key,
                        type,
                        new CatalogContentDTO(content, null, null, helpers.getOrDefault(key, List.of())));
            } catch (InvalidInputException failure) {
                throw new IllegalArgumentException(ROOT + path + ": " + failure.getMessage(), failure);
            }
        });
        checkLinks(entries, helpers.keySet());
        return Collections.unmodifiableMap(entries);
    }

    private static void add(Map<String, Entry> entries, String key, LearningType type, CatalogContentDTO content) {
        if (entries.put(key, new Entry(type, content)) != null) throw refused("Two entries have the key " + key + ".");
    }

    private static void checkLinks(Map<String, Entry> entries, Set<String> targets) {
        for (var key : targets) {
            var target = entries.get(key);
            if (target == null || target.type().kind() == LearningKind.OUTCOME)
                throw refused("helped-by names " + key + ", which is no activity and no resource.");
        }
        var useful = new HashSet<String>();
        entries.forEach((key, target) -> {
            for (var helper : target.content().helpedBy()) {
                var from = entries.get(helper);
                if (from == null) throw refused(key + " names " + helper + ", which does not exist.");
                if (!from.type().canHelpWith(target.type())) throw refused(helper + " cannot help with " + key + ".");
                useful.add(helper);
            }
        });
        entries.forEach((key, entry) -> {
            if (entry.type() != LearningType.COMPETENCY && !useful.contains(key))
                throw refused(key + " helps with nothing.");
        });
    }

    private static LearningType outcomeType(String word) {
        return switch (word) {
            case "competency" -> LearningType.COMPETENCY;
            case "learning-outcome" -> LearningType.LEARNING_OUTCOME;
            default -> throw refused(word + " is no type of an outcome.");
        };
    }

    /** A list of keys in order, each of them once. */
    private static List<String> keys(JsonNode node, String field) {
        var keys = new LinkedHashSet<String>();
        for (var one : list(node, field)) {
            if (!one.isString()) throw refused(field + " holds something that is no key.");
            if (!keys.add(key(one.asString()))) throw refused(field + " names " + one.asString() + " twice.");
        }
        return List.copyOf(keys);
    }

    private static JsonNode list(JsonNode node, String field) {
        var list = node.path(field);
        if (!list.isArray() || list.isEmpty()) throw refused(field + " must be a list with entries.");
        return list;
    }

    private static String key(String key) {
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
            for (var part : FOLDERS.keySet()) {
                var root = ROOT + part + "/";
                for (var file : new PathMatchingResourcePatternResolver().getResources("classpath*:" + root + "**/*")) {
                    var url = file.getURL().toExternalForm();
                    if (url.endsWith("/") || !file.isReadable()) continue;
                    var path = url.substring(url.lastIndexOf("/" + root) + root.length() + 1);
                    int split = path.indexOf('/');
                    if (split < 0) throw new IllegalArgumentException(root + path + " lies in no folder.");
                    folders.computeIfAbsent(part + "/" + path.substring(0, split), _ -> new TreeMap<>())
                            .put(path.substring(split + 1), file.getContentAsString(StandardCharsets.UTF_8));
                }
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read the files in " + ROOT, failure);
        }
        return folders;
    }
}
