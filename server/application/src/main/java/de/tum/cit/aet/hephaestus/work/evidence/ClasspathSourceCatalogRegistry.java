package de.tum.cit.aet.hephaestus.work.evidence;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public final class ClasspathSourceCatalogRegistry {
    public static final String CURRENT_VERSION_VALUE = "3.2.0";
    public static final SourceContractVersion CURRENT_VERSION = new SourceContractVersion(CURRENT_VERSION_VALUE);
    static final String CATALOG_RESOURCE = "contracts/source-use/" + CURRENT_VERSION_VALUE + "/catalog.json";
    static final String USE_DECISIONS_RESOURCE =
            "contracts/source-use/" + CURRENT_VERSION_VALUE + "/source-use-decisions.json";

    /**
     * The earlier contracts whose pins the current one still accepts, oldest first: a minor version adds sources and
     * changes none it keeps. A pin to one is accepted for a source whose catalog entry and use decisions are identical
     * in both, and a changed source ends the acceptance (item-source-contract.mdx, Compatible earlier versions).
     */
    public static final List<String> EARLIER_VERSIONS = List.of("3.0.0", "3.1.0");

    private final SourceCatalog catalog;
    private final String catalogDigest;
    private final Map<String, SourceUseDecision> useDecisions;
    private final Map<String, Set<SourceKind>> earlierSources;
    private final Clock clock;

    @Autowired
    public ClasspathSourceCatalogRegistry(JsonMapper objectMapper, Clock clock) {
        this(
                objectMapper,
                clock,
                new ClassPathResource(CATALOG_RESOURCE),
                new ClassPathResource(USE_DECISIONS_RESOURCE));
    }

    ClasspathSourceCatalogRegistry(
            JsonMapper objectMapper, Clock clock, Resource catalogResource, Resource decisionsResource) {
        this.clock = clock;
        var mapper = StrictJson.configure(objectMapper.rebuild())
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .build();
        byte[] catalogBytes = readBytes(catalogResource);
        this.catalog = checkVersion(mapper.readValue(catalogBytes, SourceCatalog.class));
        this.catalogDigest = sha256(catalogBytes);
        byte[] decisionBytes = readBytes(decisionsResource);
        var decisionDocument = mapper.readValue(decisionBytes, UseDecisions.class);
        this.useDecisions = decisions(decisionDocument);
        validateUseDecisions(catalog, useDecisions, decisionDocument.unusedPurposes());
        var currentCatalog = mapper.readTree(catalogBytes);
        var currentDecisions = mapper.readTree(decisionBytes);
        this.earlierSources = EARLIER_VERSIONS.stream()
                .collect(Collectors.toUnmodifiableMap(
                        version -> version,
                        version -> identicalSources(
                                currentCatalog,
                                currentDecisions,
                                mapper.readTree(readBytes(resource(version, "catalog.json"))),
                                mapper.readTree(readBytes(resource(version, "source-use-decisions.json"))))));
    }

    private static Resource resource(String version, String file) {
        return new ClassPathResource("contracts/source-use/" + version + "/" + file);
    }

    /**
     * Whether a definition pinned to {@code contract} can read these sources under the current catalog: the current
     * contract, or an earlier one while every source it reads is identical in both.
     */
    public boolean acceptsPin(String contract, Collection<SourceKind> reads) {
        if (contract.equals(CURRENT_VERSION_VALUE)) return true;
        var identical = earlierSources.get(contract);
        return identical != null && identical.containsAll(reads);
    }

    /** The sources whose catalog entry and use decisions are the same in an earlier and in the current contract. */
    public Set<SourceKind> acceptedSources(String earlierVersion) {
        return earlierSources.getOrDefault(earlierVersion, Set.of());
    }

    /** The sources whose catalog entry and every use decision it names are equal in both contracts. */
    static Set<SourceKind> identicalSources(
            JsonNode catalog, JsonNode decisions, JsonNode earlierCatalog, JsonNode earlierDecisionDocument) {
        var current = entries(catalog);
        var earlier = entries(earlierCatalog);
        var currentDecisions = decisionNodes(decisions);
        var earlierDecisions = decisionNodes(earlierDecisionDocument);
        var identical = new HashSet<SourceKind>();
        earlier.forEach((kind, entry) -> {
            var now = current.get(kind);
            if (now == null || !now.equals(entry)) return;
            boolean decisionsKept = true;
            for (JsonNode id : entry.path("useDecisionIds")) {
                var before = earlierDecisions.get(id.asString());
                if (before == null || !before.equals(currentDecisions.get(id.asString()))) decisionsKept = false;
            }
            if (decisionsKept) identical.add(new SourceKind(kind));
        });
        return Set.copyOf(identical);
    }

    private static Map<String, JsonNode> entries(JsonNode catalog) {
        var entries = new HashMap<String, JsonNode>();
        catalog.path("sources")
                .forEach(source -> entries.put(source.path("kind").asString(), source));
        return entries;
    }

    private static Map<String, JsonNode> decisionNodes(JsonNode document) {
        var nodes = new HashMap<String, JsonNode>();
        document.path("decisions").forEach(decision -> {
            // expiresAt has no effect, so a later contract that leaves it out keeps the same decision.
            var kept = decision.deepCopy();
            if (kept instanceof ObjectNode object) object.remove("expiresAt");
            nodes.put(decision.path("id").asString(), kept);
        });
        return nodes;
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

    /** Only a reviewed decision in effect for this source and purpose permits a runtime read. */
    public boolean isSourceUsePermitted(SourceKind kind, SourceUsePurpose purpose) {
        return requireSource(kind).useDecisionIds().stream()
                .map(this::requireUseDecision)
                .anyMatch(decision -> decision.permitsAt(clock.instant(), purpose));
    }

    public SourceUseDecision requireUseDecision(String decisionId) {
        SourceUseDecision decision = useDecisions.get(decisionId);
        if (decision == null) throw new IllegalArgumentException("Unknown source-use decision: " + decisionId);
        return decision;
    }

    private static SourceCatalog checkVersion(SourceCatalog catalog) {
        if (!CURRENT_VERSION.equals(catalog.version()))
            throw new IllegalStateException("Catalog resource has unexpected version: " + catalog.version());
        return catalog;
    }

    private static Map<String, SourceUseDecision> decisions(UseDecisions document) {
        if (!CURRENT_VERSION.equals(document.contractVersion()))
            throw new IllegalStateException(
                    "Source-use decisions have unexpected contract version: " + document.contractVersion());
        Map<String, SourceUseDecision> decisions = new HashMap<>();
        for (SourceUseDecision decision : document.decisions()) {
            if (decisions.put(decision.id(), decision) != null)
                throw new IllegalStateException("Duplicate source-use decision: " + decision.id());
        }
        return Map.copyOf(decisions);
    }

    private record UseDecisions(
            SourceContractVersion contractVersion,
            List<SourceUseDecision> decisions,
            List<UnusedPurposes> unusedPurposes) {
        @JsonCreator
        UseDecisions {
            Objects.requireNonNull(contractVersion, "contractVersion");
            decisions = List.copyOf(decisions);
            unusedPurposes = List.copyOf(unusedPurposes);
            if (decisions.isEmpty()) throw new IllegalArgumentException("Source-use decisions must not be empty");
        }
    }

    /** The uses that a source does not have. They carry no decision, so {@link #isSourceUsePermitted} refuses them. */
    private record UnusedPurposes(SourceKind sourceKind, List<SourceUsePurpose> purposes) {}

    private static void validateUseDecisions(
            SourceCatalog catalog, Map<String, SourceUseDecision> decisions, List<UnusedPurposes> unused) {
        Set<String> referencedDecisionIds = catalog.sources().stream()
                .flatMap(source -> source.useDecisionIds().stream())
                .collect(Collectors.toUnmodifiableSet());
        if (!decisions.keySet().equals(referencedDecisionIds)) {
            throw new IllegalStateException("Source-use decisions must match the catalog exactly");
        }
        for (var statement : unused) {
            if (catalog.source(statement.sourceKind()).isEmpty())
                throw new IllegalStateException(
                        "Unused purposes name an unknown source kind: " + statement.sourceKind());
        }
        for (SourceContract source : catalog.sources()) {
            EnumSet<SourceUsePurpose> covered = EnumSet.noneOf(SourceUsePurpose.class);
            for (String decisionId : source.useDecisionIds()) {
                SourceUseDecision decision = Objects.requireNonNull(decisions.get(decisionId));
                if (!decision.sourceKind().equals(source.kind())) {
                    throw new IllegalStateException("Source-use decision kind does not match: " + decisionId);
                }
                if (!covered.add(decision.purpose())) {
                    throw new IllegalStateException("Duplicate source-use purpose decision: " + decisionId);
                }
                if (!decision.retentionPolicy().equals(source.retentionPolicy())
                        || !decision.erasurePolicy().equals(source.erasurePolicy())) {
                    throw new IllegalStateException("Source-use decision lifecycle does not match: " + decisionId);
                }
            }
            for (var statement : unused) {
                if (!statement.sourceKind().equals(source.kind())) continue;
                for (var purpose : statement.purposes()) {
                    if (!covered.add(purpose))
                        throw new IllegalStateException(
                                "Source-use purpose is both decided and unused, or stated twice: " + source.kind());
                }
            }
            if (!covered.equals(EnumSet.allOf(SourceUsePurpose.class))) {
                throw new IllegalStateException(
                        "Each product purpose needs a source-use decision or a statement that the source does not have"
                                + " it: " + source.kind());
            }
        }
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
