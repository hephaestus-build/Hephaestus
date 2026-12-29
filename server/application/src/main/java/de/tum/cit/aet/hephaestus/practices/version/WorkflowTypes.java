package de.tum.cit.aet.hephaestus.practices.version;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/** The TypeScript declarations of the toolkit that this release gives workflow authors. */
@Component
public class WorkflowTypes {
    private static final String ROOT = "workflows/types/";

    private final Map<String, String> files;

    public WorkflowTypes() {
        var declarations = new TreeMap<String, String>();
        try {
            var resources = new PathMatchingResourcePatternResolver().getResources("classpath*:" + ROOT + "**/*.d.ts");
            for (var resource : resources) {
                String url = resource.getURL().toExternalForm();
                int start = url.lastIndexOf("/" + ROOT);
                if (start >= 0)
                    declarations.put(
                            url.substring(start + ROOT.length() + 1),
                            resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read the workflow declarations.", failure);
        }
        files = Map.copyOf(declarations);
    }

    public Map<String, String> files() {
        return files;
    }
}
