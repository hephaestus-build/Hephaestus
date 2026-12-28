package de.tum.cit.aet.hephaestus.work.evidence;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Source catalog registries that differ from the shipped one, for tests outside this package. */
public final class SourceCatalogTestRegistries {

    /** The shipped registry, except that the current catalog changed the description of one source. */
    public static ClasspathSourceCatalogRegistry withChangedSource(String kind) {
        var mapper = JsonMapper.builder().build();
        var catalog = read(mapper, ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        for (var source : catalog.path("sources")) {
            if (source.path("kind").asString().equals(kind)) ((ObjectNode) source).put("description", "Changed");
        }
        return new ClasspathSourceCatalogRegistry(mapper, new ByteArrayResource(mapper.writeValueAsBytes(catalog)));
    }

    /** The shipped registry, except that it refuses one use of a source. */
    public static ClasspathSourceCatalogRegistry withoutUse(SourceKind source, SourceUsePurpose purpose) {
        var mapper = JsonMapper.builder().build();
        var catalog = read(mapper, ClasspathSourceCatalogRegistry.CATALOG_RESOURCE);
        for (var entry : catalog.path("sources")) {
            if (!entry.path("kind").asString().equals(source.value())) continue;
            var uses = (ArrayNode) entry.path("permittedUses");
            for (int i = 0; i < uses.size(); i++) {
                if (uses.get(i).asString().equals(purpose.name())) {
                    uses.remove(i);
                    break;
                }
            }
        }
        return new ClasspathSourceCatalogRegistry(mapper, new ByteArrayResource(mapper.writeValueAsBytes(catalog)));
    }

    private static ObjectNode read(JsonMapper mapper, String resource) {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            return (ObjectNode) mapper.readTree(input);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private SourceCatalogTestRegistries() {}
}
