package de.tum.cit.aet.hephaestus.practices.files;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

public final class ShippedPractices {
    public static final String INDEX = "practices/catalog.yaml";

    private ShippedPractices() {}

    public static JsonNode index() {
        try (var input = new ClassPathResource(INDEX).getInputStream()) {
            return YAMLMapper.builder().build().readTree(input);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Cannot read " + INDEX, failure);
        }
    }

    /** Spring enumerates the entries of a nested Boot JAR as well as an unpacked class path. */
    public static Map<String, Map<String, String>> folders() {
        var folders = new TreeMap<String, Map<String, String>>();
        try {
            for (var resource :
                    new PathMatchingResourcePatternResolver().getResources("classpath*:practices/*/*/**/*")) {
                var url = resource.getURL().toExternalForm();
                if (url.endsWith("/") || !resource.isReadable()) continue;
                String path = url.substring(url.lastIndexOf("/practices/") + "/practices/".length());
                int split = path.indexOf('/', path.indexOf('/') + 1);
                if (split < 0) continue;
                folders.computeIfAbsent(path.substring(0, split), ignored -> new TreeMap<>())
                        .put(path.substring(split + 1), resource.getContentAsString(StandardCharsets.UTF_8));
            }
            return folders;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read shipped practices: " + failure.getMessage(), failure);
        }
    }
}
