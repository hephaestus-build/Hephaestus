package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.NativeIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The restored accounts that a fact about one person reaches: the account it names, and each account that holds one of
 * the person's identities and that nobody ever signed in to.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoveryPeople {
    private final PersonIdentityResolver resolver;
    private final Removals removals;
    private final RestoredPeople people;

    /**
     * @throws IllegalArgumentException when a fact names an identity that its provider cannot have given, or erases one
     *     that another person linked later
     */
    Reach reach(List<Replay> replays) {
        var providers = resolver.providers();
        Map<NativeIdentity, List<PersonIdentity>> addresses = new HashMap<>();
        for (var fact : replays)
            for (var identity : RecoveryOrder.linkedIdentities(fact)) {
                identity.requireExact();
                addresses.computeIfAbsent(identity, named -> addresses(named, providers));
            }
        Set<PersonIdentity> erasedIdentities = new HashSet<>();
        for (var erasure : RecoveryOrder.of(replays, PrivacyJournalKind.PERSON_ERASED)) {
            var identities = RecoveryOrder.identities(erasure);
            for (var identity : identities)
                erasedIdentities.addAll(addresses.computeIfAbsent(identity, named -> addresses(named, providers)));
            for (var identity : identities) {
                var linkedAt = linkedAt(identity, identities);
                if (linkedAt != null
                        && people.linkedByAnotherAfter(linkedAt, Objects.requireNonNull(addresses.get(identity)), (Long)
                                erasure.refs().get("accountId"))) throw new IllegalArgumentException();
            }
        }
        return new Reach(addresses, erasedIdentities, RecoveryOrder.erasedAccounts(replays));
    }

    /** The latest link of this exact subject, including facts recorded after a previous link ended. */
    private static @Nullable Instant linkedAt(NativeIdentity identity, Collection<NativeIdentity> listed) {
        return listed.stream()
                .filter(other -> other.linkedAt(null).equals(identity.linkedAt(null)))
                .map(NativeIdentity::linkedAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
    }

    private static List<PersonIdentity> addresses(
            NativeIdentity identity, List<PersonIdentityResolver.Provider> providers) {
        return providers.stream()
                .filter(provider ->
                        provider.type().equals(identity.providerType()) && provider.id() == identity.serverId())
                .map(provider -> new PersonIdentity(provider.id(), identity.subject(), identity.teamId()))
                .toList();
    }

    /** What one recovery run reaches, and which identities it could not reach. */
    @RequiredArgsConstructor
    final class Reach {
        private final Map<NativeIdentity, List<PersonIdentity>> addresses;

        /** The identities that an erasure of this run lists, at the exact server named in each fact. */
        private final Set<PersonIdentity> erasedIdentities;

        private final Set<Long> erased;
        private final Set<NativeIdentity> notReached = new HashSet<>();

        /**
         * The accounts for a block or an AI choice. An identity without an account gets one, so the next sync and the
         * next sign-in meet the fact. An erased identity gets none, and neither does one that only signs people in. The
         * new account belongs to the last link that any fact names, whatever the order of the facts, so an earlier link
         * does not reach it.
         */
        List<Long> accountsOrNew(Replay fact) {
            return accounts(fact, true);
        }

        /** The facts, and each end of a membership once more for each account that it reaches. */
        List<Replay> forEachAccount(List<Replay> replays) {
            return replays.stream()
                    .flatMap(fact -> switch (fact.kind()) {
                        case MEMBERSHIP_ENDED ->
                            accounts(fact, false).stream().map(accountId -> about(fact, accountId));
                        default -> Stream.of(fact);
                    })
                    .toList();
        }

        /** The identities that a fact names and that no account of its person holds. */
        int notReached() {
            return notReached.size();
        }

        private List<Long> accounts(Replay fact, boolean orNew) {
            long named = RecoveryOrder.id(fact, "accountId");
            Set<Long> reached = new LinkedHashSet<>(List.of(named));
            var listed = RecoveryOrder.linkedIdentities(fact);
            for (var identity : listed) {
                var at = Objects.requireNonNull(addresses.get(identity));
                if (at.stream().anyMatch(this::isErased)) continue;
                var linkedAt = linkedAt(identity, listed);
                var owners = people.ownersOf(named, at, linkedAt);
                reached.addAll(owners.accounts());
                if (owners.otherPerson()) notReached.add(identity.linkedAt(null));
                if (owners.otherPerson() || !owners.accounts().isEmpty() || erased.contains(named)) continue;
                newAccountFor(identity, linkedAt, orNew)
                        .ifPresentOrElse(reached::add, () -> notReached.add(identity.linkedAt(null)));
            }
            return List.copyOf(reached);
        }

        private Optional<Long> newAccountFor(NativeIdentity identity, @Nullable Instant linkedAt, boolean orNew) {
            var at = Objects.requireNonNull(addresses.get(identity));
            if (!orNew || at.isEmpty()) return Optional.empty();
            var last = linkedAt(identity, addresses.keySet());
            if (linkedAt != null && last != null && linkedAt.isBefore(last)) return Optional.empty();
            return people.newAccountFor(at.getFirst(), last);
        }

        private boolean isErased(PersonIdentity identity) {
            return erasedIdentities.contains(identity)
                    || removals.isRemoved(identity.serverId(), identity.subject(), identity.teamId());
        }

        private static Replay about(Replay fact, long accountId) {
            Map<String, Object> refs = new HashMap<>(fact.refs());
            refs.put("accountId", accountId);
            return new Replay(fact.entryId(), fact.kind(), refs, fact.recordedAt(), fact.idMarks());
        }
    }
}
