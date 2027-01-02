package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.evidence.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.runs.context.CitedSourceAccess;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
public class EvidenceDeliveryAuthorization implements EvidenceAuthorization {
    private final ItemDescriptorRegistry descriptors;
    private final WorkDeclarations work;
    private final CitedSourceAccess access;
    private final CheckEvidenceQuery evidence;

    @Override
    public boolean permits(long workspaceId, ReviewCheck check, SourceUsePurpose purpose) {
        return check.getId() != null
                && permitsAll(workspaceId, List.of(check.facts()), purpose).contains(check.getId());
    }

    @Override
    public Set<UUID> permitsAll(long workspaceId, Collection<CheckFacts> checks, SourceUsePurpose purpose) {
        return permitted(workspaceId, checks, purpose, Set::copyOf);
    }

    /**
     * A new delivery also verifies the full citations, so it needs each check's whole record. It checks each citation's
     * own source kind as well, so it never rests on recorded kinds alone.
     */
    @Override
    public Set<UUID> permitsForNewDelivery(long workspaceId, Collection<ReviewCheck> checks, SourceUsePurpose purpose) {
        Map<UUID, ReviewCheck> byId = checks.stream()
                .filter(check -> check.getId() != null)
                .collect(Collectors.toMap(ReviewCheck::getId, Function.identity(), (first, second) -> first));
        return permitted(
                workspaceId, byId.values().stream().map(ReviewCheck::facts).toList(), purpose, proven -> {
                    var citations = evidence.citations(
                            workspaceId,
                            proven.stream()
                                    .map(id -> Objects.requireNonNull(byId.get(id)))
                                    .toList());
                    var selected = work.selected(
                            workspaceId,
                            proven.stream()
                                    .map(id ->
                                            Objects.requireNonNull(byId.get(id)).getItemId())
                                    .collect(Collectors.toSet()));
                    return proven.stream()
                            .filter(id -> {
                                var check = Objects.requireNonNull(byId.get(id)).facts();
                                var declaration = selected.get(check.itemId());
                                if (declaration == null) return false;
                                var own = check.sourceKinds();
                                var quotes = citations.getOrDefault(id, List.of());
                                return own != null && sendable(quotes, purpose) && declared(declaration, own, quotes);
                            })
                            .collect(Collectors.toSet());
                });
    }

    @Override
    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return access.asOneRead(workspaceId, read);
    }

    /** {@code verified} narrows the live, proven checks to those whose citations a new delivery may send. */
    private Set<UUID> permitted(
            long workspaceId,
            Collection<CheckFacts> checks,
            SourceUsePurpose purpose,
            Function<List<UUID>, Set<UUID>> verified) {
        Set<UUID> permitted = new HashSet<>();
        var current = checks.stream()
                .filter(check -> check.workspaceId() == workspaceId)
                .toList();
        var live = access.permitsAll(workspaceId, current, purpose);
        var proven = current.stream().map(CheckFacts::id).filter(live::contains).toList();
        if (proven.isEmpty()) return Set.copyOf(permitted);
        var problemCitations = evidence.problemCitations(workspaceId, proven);
        var deliverable = verified.apply(proven);
        for (var check : current) {
            if (deliverable.contains(check.id())
                    && kindsPermit(check, problemCitations.getOrDefault(check.id(), List.of()), purpose))
                permitted.add(check.id());
        }
        return Set.copyOf(permitted);
    }

    /**
     * Every source that the check rests on, cited or consulted, must be usable for the purpose. A check that rests on
     * no source at all is not permitted, and neither is one whose sources are not all named.
     */
    private boolean kindsPermit(CheckFacts check, List<JsonNode> problemCitations, SourceUsePurpose purpose) {
        var own = check.sourceKinds();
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
                if (!descriptors.isSourceUsePermitted(new SourceKind(kind), purpose)) return false;
            }
            return true;
        } catch (IllegalArgumentException unknownSource) {
            return false;
        }
    }

    private static boolean declared(
            WorkDeclarations.Declaration declaration, List<String> own, List<JsonNode> citations) {
        try {
            return own.stream().map(SourceKind::new).allMatch(declaration.sources()::contains)
                    && citations.stream()
                            .map(citation ->
                                    new SourceKind(citation.path("sourceKind").asString()))
                            .allMatch(declaration.sources()::contains);
        } catch (IllegalArgumentException unknown) {
            return false;
        }
    }
}
