package de.tum.cit.aet.hephaestus.work.evidence;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
public final class ClasspathSourceCatalogRegistry {
    public static final String CURRENT_VERSION_VALUE = "3.4.0";
    public static final SourceContractVersion CURRENT_VERSION = new SourceContractVersion(CURRENT_VERSION_VALUE);
    static final String CATALOG_RESOURCE = "contracts/source-use/" + CURRENT_VERSION_VALUE + "/catalog.json";
    public static final List<String> EARLIER_VERSIONS = List.of();

    private final SourceCatalog catalog;
    private final String catalogDigest;

    @Autowired
    public ClasspathSourceCatalogRegistry(JsonMapper objectMapper) {
        this(objectMapper, new ClassPathResource(CATALOG_RESOURCE));
    }

    // The practice fixtures still supply a clock until the practice contract pins are removed.
    public ClasspathSourceCatalogRegistry(JsonMapper objectMapper, Clock clock) {
        this(objectMapper);
    }

    ClasspathSourceCatalogRegistry(JsonMapper objectMapper, Resource catalogResource) {
        var mapper = StrictJson.configure(objectMapper.rebuild())
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .build();
        byte[] catalogBytes = readBytes(catalogResource);
        this.catalog = checkVersion(mapper.readValue(catalogBytes, SourceCatalog.class));
        this.catalogDigest = sha256(catalogBytes);
    }

    public boolean acceptsPin(String contract, Collection<SourceKind> reads) {
        return CURRENT_VERSION_VALUE.equals(contract);
    }

    public Set<SourceKind> acceptedSources(String earlierVersion) {
        return Set.of();
    }

    public SourceCatalog current() {
        return catalog;
    }

    public String catalogDigest() {
        return catalogDigest;
    }

    public SourceContract requireSource(SourceKind kind) {
        return catalog.source(kind).orElseThrow(() -> new IllegalArgumentException("Unknown source kind: " + kind));
    }

    public boolean isSourceUsePermitted(SourceKind kind, SourceUsePurpose purpose) {
        return requireSource(kind).permittedUses().contains(purpose);
    }

    private static SourceCatalog checkVersion(SourceCatalog catalog) {
        if (!CURRENT_VERSION.equals(catalog.version()))
            throw new IllegalStateException("Catalog resource has unexpected version: " + catalog.version());
        return catalog;
    }

    private static byte[] readBytes(Resource resource) {
        try (InputStream input = resource.getInputStream()) {
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot read source contract resource: " + resource, exception);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
