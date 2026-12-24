package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The refusals of the people of a result's work: the developer whom the result is about, and anyone who keeps a part of
 * the work from AI that the result could read (ADR 0178 § Update — 2026-12-22). It also names the one source access
 * that owns a work item.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultWorkRefusals {
    private final List<ItemSourceAccess> access;
    private final ReviewPracticeQueries practices;
    private final ObjectMapper mapper;

    /** What the checks read, once per authorization read of many results. */
    interface Reads {
        Optional<ItemRef> item(long workspaceId, long itemId);

        List<Problem> problems(ResultFacts result);

        /** Empty when the result names no practice version, or its definition cannot be read. */
        Optional<Set<SourceKind>> declaredSources(ResultFacts result);

        Optional<AccountDirectory.AccountView> account(long accountId);

        boolean accountSuppressed(long accountId);

        /** Whether some person keeps a part of {@code item} from {@code audience}. */
        boolean partlyWithheld(ItemSourceAccess owner, ItemRef item, SourceReadAudience audience);
    }

    /** The one source access that owns the kind of {@code item}; empty when none or more than one do. */
    Optional<ItemSourceAccess> owner(ItemRef item) {
        var owners = access.stream()
                .filter(owner -> owner.kinds().contains(item.kind()))
                .toList();
        return owners.size() == 1 ? Optional.of(owners.getFirst()) : Optional.empty();
    }

    /**
     * Whether the developer whom the result is about still permits it: they have not chosen <b>No AI</b>, for a read by
     * or for AI, and their account is not blocked, erased or being erased. The work item's source asks only about the
     * subjects of the work, and the developer need not be one of them.
     */
    static boolean developerPermits(ResultFacts result, SourceReadAudience audience, Reads reads) {
        var developerId = result.developerId();
        if (developerId == null) return true;
        var found = reads.account(developerId);
        if (found.isEmpty() || reads.accountSuppressed(developerId)) return false;
        var developer = found.orElseThrow();
        return (developer.status() == Account.Status.ACTIVE || developer.status() == Account.Status.UNCLAIMED)
                && !ResultSourceAuthorization.refusesAi(audience, developer.aiChoice());
    }

    /**
     * Whether the result could read a part of its work that some people keep from AI: what it cites or consulted, and
     * every source that its practice declares. A result whose practice cannot be read counts as one that could read
     * every part.
     */
    boolean readsWithheldPart(
            ResultFacts result, @Nullable List<String> kinds, SourceReadAudience audience, Reads reads) {
        var item = reads.item(result.workspaceId(), result.itemId());
        if (item.isEmpty()) return true;
        Set<SourceKind> consulted = null;
        Set<String> cited = new HashSet<>();
        try {
            if (kinds != null)
                consulted = kinds.stream().map(SourceKind::new).collect(Collectors.toCollection(HashSet::new));
            for (var problem : reads.problems(result))
                for (var citation : problem.getCitations()) {
                    var kind = citation.path("sourceKind");
                    if (consulted != null && kind.isString()) consulted.add(new SourceKind(kind.asString()));
                    var path = citation.path("path");
                    if (path.isString()) cited.add(path.asString());
                }
        } catch (IllegalArgumentException unavailable) {
            return true;
        }
        var found = owner(item.orElseThrow());
        if (found.isEmpty()) return true;
        var owner = found.orElseThrow();
        // Nobody refuses any part of most work, and the practice is then not read.
        if (!reads.partlyWithheld(owner, item.orElseThrow(), audience)) return false;
        var declared = reads.declaredSources(result);
        if (consulted == null || declared.isEmpty()) return true;
        consulted.addAll(declared.orElseThrow());
        return owner.readsWithholdablePart(consulted, cited);
    }

    /**
     * The sources that each found practice version among {@code versionIds} declares, and so could read: the agent's
     * read tools refuse any other. A version whose definition cannot be read maps to empty; a missing one is absent.
     */
    Map<Long, Optional<Set<SourceKind>>> declaredSources(long workspaceId, Collection<Long> versionIds) {
        Map<Long, Optional<Set<SourceKind>>> declared = new HashMap<>();
        practices
                .versions(workspaceId, Set.copyOf(versionIds))
                .forEach((id, version) -> declared.put(id, sourcesOf(version.definition())));
        return declared;
    }

    private Optional<Set<SourceKind>> sourcesOf(JsonNode recorded) {
        try {
            var definition = mapper.treeToValue(recorded, PracticeDefinition.class);
            var reads = new ArrayList<>(definition.reads().sources());
            var scan = definition.scan();
            if (scan != null) reads.addAll(scan.reads().sources());
            return Optional.of(reads.stream().map(read -> read.source()).collect(Collectors.toSet()));
        } catch (JacksonException | IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }
}
