package de.tum.cit.aet.hephaestus.work.evidence;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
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
        return new ClasspathSourceCatalogRegistry(
                mapper,
                Clock.systemUTC(),
                new ByteArrayResource(mapper.writeValueAsBytes(catalog)),
                new ClassPathResource(ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE),
                new ClassPathResource(ClasspathSourceCatalogRegistry.PREDECESSOR_CATALOG_RESOURCE),
                new ClassPathResource(ClasspathSourceCatalogRegistry.PREDECESSOR_USE_DECISIONS_RESOURCE));
    }

    /** The shipped registry, except that the review of this one use is still to come. */
    public static ClasspathSourceCatalogRegistry withoutUse(SourceKind source, SourceUsePurpose purpose) {
        var mapper = JsonMapper.builder().build();
        var document = read(mapper, ClasspathSourceCatalogRegistry.USE_DECISIONS_RESOURCE);
        for (var decision : document.path("decisions")) {
            if (decision.path("sourceKind").asString().equals(source.value())
                    && decision.path("purpose").asString().equals(purpose.name()))
                ((ObjectNode) decision).put("decidedAt", "9999-01-01T00:00:00Z");
        }
        return new ClasspathSourceCatalogRegistry(
                mapper,
                Clock.systemUTC(),
                new ClassPathResource(ClasspathSourceCatalogRegistry.CATALOG_RESOURCE),
                new ByteArrayResource(mapper.writeValueAsBytes(document)));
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
