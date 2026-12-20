package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.model.DeliveryResult;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.DeliveryReads;
import de.tum.cit.aet.hephaestus.reviews.result.ResultEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultProofAccess;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Delivery checks retained proof and live visibility without requiring a retained runtime job. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class EvidenceDeliveryAuthorization implements EvidenceAuthorization, DeliveryReads {
    private final ClasspathSourceCatalogRegistry sourceCatalogs;
    private final CitedSourceAccess access;
    private final ResultEvidenceQuery evidence;

    @Override
    public Set<UUID> permitsAll(long workspaceId, Collection<ResultFacts> results, SourceUsePurpose purpose) {
        return permitted(workspaceId, results, purpose, false, Set::copyOf);
    }

    /**
     * A new delivery also verifies the full citations, so it needs each result's whole record. It checks each citation's
     * own source kind as well, so it never rests on recorded kinds alone.
     */
    @Override
    public Set<UUID> permitsForNewDelivery(long workspaceId, Collection<Result> results, SourceUsePurpose purpose) {
        Map<UUID, Result> firstRows = results.stream()
                .filter(result -> result.getId() != null)
                .collect(Collectors.toMap(Result::getId, Function.identity(), (first, second) -> first));
        // A later duplicate row stays unread, and the values keep the iteration order of the first rows.
        Map<UUID, DeliveryResult> byId = new LinkedHashMap<>();
        firstRows.forEach((id, result) -> byId.put(id, result.delivery()));
        return newDelivery(workspaceId, byId, purpose);
    }

    @Override
    public Set<UUID> permitted(long workspaceId, Collection<DeliveryResult> results, SourceUsePurpose purpose) {
        return newDelivery(
                workspaceId,
                results.stream()
                        .filter(result -> result.facts().id() != null)
                        .collect(Collectors.toMap(
                                result -> result.facts().id(), Function.identity(), (first, second) -> first)),
                purpose);
    }

    /** The proof of a new delivery, on the first value of each id. */
    private Set<UUID> newDelivery(long workspaceId, Map<UUID, DeliveryResult> byId, SourceUsePurpose purpose) {
        return permitted(
                workspaceId, byId.values().stream().map(DeliveryResult::facts).toList(), purpose, true, proven -> {
                    var citations = evidence.citations(
                            workspaceId,
                            proven.stream()
                                    .map(id -> Objects.requireNonNull(byId.get(id)))
                                    .toList());
                    return proven.stream()
                            .filter(id -> sendable(citations.getOrDefault(id, List.of()), purpose))
                            .collect(Collectors.toSet());
                });
    }

    @Override
    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return access.asOneRead(workspaceId, read);
    }

    /** {@code verified} narrows the live, proven results to those whose citations a new delivery may send. */
    private Set<UUID> permitted(
            long workspaceId,
            Collection<ResultFacts> results,
            SourceUsePurpose purpose,
            boolean newDelivery,
            Function<List<UUID>, Set<UUID>> verified) {
        var owned = results.stream()
                .filter(result -> result.workspaceId() == workspaceId)
                .filter(result -> !newDelivery || !result.migratedHistory())
                .toList();
        Set<UUID> permitted = new HashSet<>(access.permitsAllHistory(
                workspaceId,
                owned.stream()
                        .filter(result -> ResultProofAccess.readsAsHistory(result, purpose))
                        .toList(),
                purpose));
        var current = owned.stream()
                .filter(result -> !ResultProofAccess.readsAsHistory(result, purpose))
                .toList();
        var live = access.permitsAll(workspaceId, current, purpose);
        var proven =
                current.stream().map(ResultFacts::id).filter(live::contains).toList();
        if (proven.isEmpty()) return Set.copyOf(permitted);
        var problemCitations = evidence.problemCitations(workspaceId, proven);
        var deliverable = verified.apply(proven);
        for (var result : current) {
            if (deliverable.contains(result.id())
                    && kindsPermit(result, problemCitations.getOrDefault(result.id(), List.of()), purpose))
                permitted.add(result.id());
        }
        return Set.copyOf(permitted);
    }

    /**
     * Every source that the result rests on, cited or consulted, must be usable for the purpose. A result that rests on
     * no source at all is not permitted, and neither is one whose sources are not all named.
     */
    private boolean kindsPermit(ResultFacts result, List<JsonNode> problemCitations, SourceUsePurpose purpose) {
        var own = result.sourceKinds();
        if (own == null) return false;
        List<String> kinds = new ArrayList<>(own);
        problemCitations.forEach(
                citation -> kinds.add(citation.path("sourceKind").asString()));
        return usable(kinds, purpose);
    }

    /** Verified citations, each from a source usable for the purpose. */
    private boolean sendable(List<JsonNode> citations, SourceUsePurpose purpose) {
        var proof = JsonNodeFactory.instance.arrayNode();
        citations.forEach(proof::add);
        return CitationVerification.isVerified(proof)
                && usable(
                        citations.stream()
                                .map(citation -> citation.path("sourceKind").asString())
                                .toList(),
                        purpose);
    }

    private boolean usable(List<String> kinds, SourceUsePurpose purpose) {
        if (kinds.isEmpty()) return false;
        try {
            for (var kind : kinds) {
                if (!sourceCatalogs.isSourceUsePermitted(new SourceKind(kind), purpose)) return false;
            }
            return true;
        } catch (IllegalArgumentException unknownSource) {
            return false;
        }
    }
}
