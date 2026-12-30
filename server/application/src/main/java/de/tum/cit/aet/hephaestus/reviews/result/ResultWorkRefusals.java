package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The refusals of the people of a result's work: the developer whom the result is about, and anyone who keeps a part of
 * the work from AI that the result could read (ADR 0178 § Update — 2026-12-22). It also names the one source access
 * that owns a work item, and the work items whose source names a removed person.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultWorkRefusals {
    private final List<ItemSourceAccess> access;
    private final SourceSuppressions sources;
    private final ReviewPracticeQueries practices;
    private final JsonMapper json;
    private final ClasspathSourceCatalogRegistry catalog;

    /** What tells which part of its work a result could read. */
    interface SourceReads {
        /** Where the problems that the result saw are quoted. */
        List<EvidenceRepository.ProblemQuote> problemQuotes(ResultFacts result);

        /** Empty when the result names no practice version, or its definition cannot be read. */
        Optional<Set<SourceKind>> declaredSources(ResultFacts result);
    }

    /** What the checks read, once per authorization read of many results. */
    interface Reads extends SourceReads {
        Optional<ItemRef> item(long workspaceId, long itemId);

        Optional<People.AccountView> account(long accountId);

        boolean accountSuppressed(long accountId);

        /** Whether some person keeps a part of {@code item} from {@code audience}. */
        boolean partlyWithheld(ItemSourceAccess owner, ItemRef item, SourceReadAudience audience);

        /** Whether an erasure removed an author of the part of {@code item} that people can withhold. */
        boolean partlyErased(ItemSourceAccess owner, ItemRef item);

        /**
         * The account of a person that a copy record names, none for a person without one. Empty when the person is
         * erased or being erased, or nobody can tell whose the identity is.
         */
        Optional<Optional<Long>> accountOf(PersonCopyIdentity person);
    }

    /** What a result says it read. {@code consulted} is null when one of its sources is not named. */
    private record Named(@Nullable Set<SourceKind> consulted, Set<String> cited) {}

    /** The one source access that owns {@code item}; empty when none or more than one do. */
    Optional<ItemSourceAccess> owner(ItemRef item) {
        return ItemSourceAccess.owner(access, item);
    }

    /** Whether {@code purpose} may use each of these source kinds. A name that no source has refuses. */
    boolean permitsKinds(Collection<String> kinds, SourceUsePurpose purpose) {
        try {
            return kinds.stream().allMatch(kind -> catalog.isSourceUsePermitted(new SourceKind(kind), purpose));
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    /** The ids of the items among {@code items}, each of {@code kind} and with a source, whose source is suppressed. */
    Set<Long> suppressedItems(long workspaceId, ItemKind kind, Collection<ItemRef> items) {
        if (kind.isDocument())
            return items.stream()
                    .filter(item -> item.workspaceId() != workspaceId
                            || sources.document(item).suppressed())
                    .map(ItemRef::itemId)
                    .collect(Collectors.toSet());
        var suppressed = sources.suppressed(
                workspaceId,
                kind.value(),
                items.stream()
                        .map(item -> Objects.requireNonNull(item.sourceId()))
                        .collect(Collectors.toSet()));
        return items.stream()
                .filter(item -> suppressed.contains(Objects.requireNonNull(item.sourceId())))
                .map(ItemRef::itemId)
                .collect(Collectors.toSet());
    }

    /**
     * Whether the developer whom the result is about still permits it: they have not chosen <b>No AI</b>, for a read by
     * or for AI, and their account is not blocked, erased or being erased. The work item's source asks only about the
     * subjects of the work, and the developer need not be one of them.
     */
    static boolean developerPermits(ResultFacts result, SourceReadAudience audience, Reads reads) {
        var developerId = result.about().accountId();
        return developerId == null || accountPermits(developerId, audience, reads);
    }

    // Only processing by or for AI honours the AI choice; every source owner reads the same audience.
    static boolean refusesAi(SourceReadAudience audience, @Nullable AiChoice choice) {
        return audience == SourceReadAudience.PROCESSING && choice == AiChoice.NO_AI;
    }

    /** The developer whom the result is about, if any. */
    static Set<Long> developers(ResultFacts result) {
        var developerId = result.about().accountId();
        return developerId == null ? Set.of() : Set.of(developerId);
    }

    /** {@link #developerPermits} of one person. */
    static boolean accountPermits(long accountId, SourceReadAudience audience, Reads reads) {
        var found = reads.account(accountId);
        if (found.isEmpty() || reads.accountSuppressed(accountId)) return false;
        var account = found.orElseThrow();
        return (account.status() == Account.Status.ACTIVE || account.status() == Account.Status.UNCLAIMED)
                && !refusesAi(audience, account.aiChoice());
    }

    /**
     * Whether the result could read a part of its work that some people keep from AI. The people are those whom the work
     * names now and those whom the result's own record names as makers of the change.
     *
     * @param kinds the source kinds that the result rests on; null when one of them is not named
     */
    boolean readsWithheldPart(
            ResultFacts result,
            @Nullable List<String> kinds,
            HistoryCustody custody,
            SourceReadAudience audience,
            Reads reads) {
        var item = reads.item(result.workspaceId(), result.itemId());
        if (item.isEmpty()) return true;
        var named = named(result, kinds, reads);
        if (named.isEmpty()) return true;
        var found = owner(item.orElseThrow());
        if (found.isEmpty()) return true;
        var owner = found.orElseThrow();
        // Nobody refuses any part of most work, and the practice is then not read.
        if (!withholdsPart(owner, item.orElseThrow(), custody, audience, reads)) return false;
        return couldReadPart(owner, result, named, reads);
    }

    /**
     * Whether some people keep a part of {@code item} from {@code audience}, for a copy that does not tell which part it
     * read: it counts as one that read the part. The people are those of {@link #readsWithheldPart}.
     */
    boolean withholdsPart(ItemRef item, HistoryCustody custody, SourceReadAudience audience, Reads reads) {
        return owner(item)
                .map(owner -> withholdsPart(owner, item, custody, audience, reads))
                .orElse(true);
    }

    private static boolean withholdsPart(
            ItemSourceAccess owner, ItemRef item, HistoryCustody custody, SourceReadAudience audience, Reads reads) {
        return reads.partlyWithheld(owner, item, audience) || recordWithholds(custody, owner, item, audience, reads);
    }

    /**
     * Whether the result's own record keeps the change from {@code audience}. The commits that are
     * stored now can differ from those that the review read. A record that does not tell who made the change asks for
     * an erased author instead. This is the one place that decides for which reader the record counts, and it counts
     * for each of them: the audience only decides whether an AI choice does.
     */
    private static boolean recordWithholds(
            HistoryCustody custody, ItemSourceAccess owner, ItemRef item, SourceReadAudience audience, Reads reads) {
        if (custody.copiedIdentities().stream()
                .filter(person -> Boolean.TRUE.equals(person.madeChange()))
                .anyMatch(person -> refuses(person, audience, reads))) return true;
        return !custody.tellsWhoMadeTheChange() && reads.partlyErased(owner, item);
    }

    private static boolean refuses(PersonCopyIdentity person, SourceReadAudience audience, Reads reads) {
        var account = reads.accountOf(person);
        if (account.isEmpty()) return true;
        return account.orElseThrow()
                .map(accountId -> !accountPermits(accountId, audience, reads))
                .orElse(false);
    }

    /**
     * Whether the result could read the part of its work that people can withhold: what it cites or consulted, and
     * every source that its practice declares. This is the one place that answers when nobody can tell it, because a
     * citation, a source or the practice version cannot be read: such a result counts as one that read the part.
     */
    private static boolean couldReadPart(
            ItemSourceAccess owner, ResultFacts result, Optional<Named> named, SourceReads reads) {
        var consulted = named.map(Named::consulted).orElse(null);
        if (named.isEmpty() || consulted == null) return true;
        var declared = reads.declaredSources(result);
        if (declared.isEmpty()) return true;
        var read = new HashSet<>(consulted);
        read.addAll(declared.orElseThrow());
        return owner.readsWithholdablePart(read, named.orElseThrow().cited());
    }

    /** {@link #couldReadPart} for a reader that has not asked anything else about the result. */
    static boolean couldReadPart(ItemSourceAccess owner, ResultFacts result, SourceReads reads) {
        return couldReadPart(owner, result, named(result, result.sourceKinds(), reads), reads);
    }

    /** Empty when a citation or a source of the result cannot be read. */
    private static Optional<Named> named(ResultFacts result, @Nullable List<String> kinds, SourceReads reads) {
        Set<SourceKind> consulted = null;
        Set<String> cited = new HashSet<>();
        try {
            if (kinds != null)
                consulted = kinds.stream().map(SourceKind::new).collect(Collectors.toCollection(HashSet::new));
            for (var quote : reads.problemQuotes(result)) {
                if (consulted != null) consulted.add(new SourceKind(quote.source()));
                var path = quote.path();
                if (path != null) cited.add(path);
            }
        } catch (IllegalArgumentException unreadable) {
            return Optional.empty();
        }
        return Optional.of(new Named(consulted, cited));
    }

    /** The sources each readable version declares. Callers treat an absent version as unknown. */
    Map<Long, Optional<Set<SourceKind>>> declaredSources(long workspaceId, Collection<Long> versionIds) {
        Map<Long, Optional<Set<SourceKind>>> declared = new HashMap<>();
        practices.versions(workspaceId, Set.copyOf(versionIds)).forEach((id, version) -> {
            var definition = PracticeDefinition.readable(json, version.definition());
            if (definition != null) {
                declared.put(
                        id,
                        Optional.of(definition.reads().sources().stream()
                                .map(PracticeReadSource::source)
                                .collect(Collectors.toSet())));
            }
        });
        return declared;
    }
}
