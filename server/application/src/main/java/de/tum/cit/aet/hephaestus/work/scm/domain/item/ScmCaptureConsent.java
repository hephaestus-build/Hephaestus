package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.cache.SnapshotMemo;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Whether privacy lets a capture export a person's content. A person refuses it who chose No AI, whose identity or
 * account is suppressed, whose account is being or was deleted, or whose identity links conflict. A refusing subject of
 * the work refuses the capture; the refusal of anyone else leaves out their own words only. A blocked account keeps its
 * own work from review, but it is no choice about AI, so the words of that person in the work of others stay. A merger,
 * an assignee and a thread resolver have no words, so their AI choice decides nothing. Their erasure refuses, and so
 * does a conflict of their identity links, because no copy receipt could then lead a later erasure to their name.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCaptureConsent {
    private final PersonIdentityResolver identities;
    private final People accounts;
    private final Removals removals;
    private final PersonDataCopyRecorder copies;
    private final IdentityProviderLookup providers;

    /**
     * Each person's decision, once per read-only snapshot: the record sources of a capture name the same people, and
     * in one snapshot every check reads the same rows.
     */
    private final SnapshotMemo<PersonIdentity, Decision> decisions = new SnapshotMemo<>(Decision.class);

    private enum Decision {
        PERMITTED,
        /** An administrator blocked the account. */
        BLOCKED,
        REFUSED,
        /** The identity's links name more than one account: it refuses, and no copy is recorded against it. */
        CONFLICTED,
        ERASED
    }

    /**
     * One person whose content a capture exports: the native identity privacy decides by, and the identity a copy of
     * their content is recorded under. A retained occasion stores both, so it needs no mirror row of the person.
     */
    public record Contributor(PersonIdentity identity, PersonCopyIdentity copy) {
        static Contributor of(User user, IdentityProviderLookup.Provider provider) {
            String key = Long.toString(user.getNativeId());
            return new Contributor(
                    new PersonIdentity(provider.id(), key, null),
                    new PersonCopyIdentity(provider.type().name(), provider.serverUrl(), key, null));
        }

        /** The same person, who wrote none of the words and changes that the capture holds. */
        Contributor named() {
            return new Contributor(identity, copy.named());
        }
    }

    /** Names {@code users} as contributors, with one read of their providers. */
    public Function<User, Contributor> contributorsFor(Collection<User> users) {
        var ids = users.stream().map(User::getProviderId).collect(Collectors.toSet());
        if (ids.contains(null))
            throw new ItemCaptureException(
                    ItemCaptureCode.STORED_RECORD_INVALID, "Contributor provider identity is unavailable");
        var instances = providers.requireByIds(ids);
        return user -> Contributor.of(user, Objects.requireNonNull(instances.get(user.getProviderId())));
    }

    public void require(Collection<User> subjects) {
        requireContributors(subjects.stream().map(contributorsFor(subjects)).toList());
    }

    /**
     * Refuses the whole capture when one of these subjects, current or retained, refuses. The first of several entries for
     * one person says whether the capture only names them.
     */
    public void requireContributors(Collection<Contributor> subjects) {
        var people = distinct(subjects);
        // A refused capture copies nobody's words, so nobody is recorded before each person is asked.
        if (people.stream().anyMatch(subject -> !permitsChange(subject))) throw withheld();
        people.forEach(subject -> copies.recordWriter(subject.copy()));
    }

    /**
     * For people the record only names, such as an assignee or a merger: their AI choice decides nothing. The record
     * writes their login, so each gets a copy receipt for a later erasure. The capture is refused for an erased person,
     * and for an identity whose links conflict, which can get no receipt.
     */
    public void requireNamed(Collection<Contributor> named) {
        for (Contributor person : distinct(named)) {
            var decision = decision(person);
            if (decision == Decision.ERASED || decision == Decision.CONFLICTED) throw withheld();
            copies.recordIdentity(person.copy().named());
        }
    }

    /**
     * Records that these people made the change that the capture may read. {@link #requireContributors} has admitted each
     * of them, and it recorded whether the capture only names them.
     */
    void recordChangeMakers(Collection<Contributor> makers) {
        makers.forEach(maker -> copies.recordChangeMaker(maker.copy()));
    }

    /** Whether AI may read this person's words in the work of others, such as in a label; it records no copy. */
    public boolean mayRead(User user, IdentityProviderLookup.Provider provider) {
        return provider.id() == user.getProviderId() && mayRead(Contributor.of(user, provider));
    }

    public boolean permitsChange(Contributor contributor) {
        return decision(contributor) == Decision.PERMITTED;
    }

    public boolean mayRead(Contributor contributor) {
        var decision = decision(contributor);
        return decision == Decision.PERMITTED || decision == Decision.BLOCKED;
    }

    /** Whether a capture of the work of others may export this person's words; it records a copy when it may. */
    public boolean admits(Contributor contributor) {
        boolean readable = mayRead(contributor);
        if (readable) copies.recordWriter(contributor.copy());
        return readable;
    }

    private static Collection<Contributor> distinct(Collection<Contributor> contributors) {
        var distinct = new LinkedHashMap<PersonIdentity, Contributor>();
        contributors.forEach(contributor -> distinct.putIfAbsent(contributor.identity(), contributor));
        return distinct.values();
    }

    static ItemCaptureException withheld() {
        return new ItemCaptureException(
                ItemCaptureCode.CONSENT_WITHHELD,
                "A person this work depends on has withheld permission to process it");
    }

    private Decision decision(Contributor contributor) {
        return decisions.get(contributor.identity(), () -> decide(contributor.identity()));
    }

    private Decision decide(PersonIdentity identity) {
        if (removals.isRemoved(identity.providerId(), identity.subject(), null)) return Decision.ERASED;
        Optional<Long> accountId;
        try {
            accountId = identities.accountFor(identity);
        } catch (ResponseStatusException conflict) {
            if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return Decision.CONFLICTED;
            throw conflict;
        }
        if (accountId.isEmpty()) return Decision.PERMITTED;
        var found = accounts.find(accountId.orElseThrow());
        if (found.isEmpty()) return Decision.ERASED;
        var account = found.orElseThrow();
        if (removals.removedAccounts(Set.of(account.id())).contains(account.id())
                || account.status() == Account.Status.DELETING
                || account.status() == Account.Status.DELETED) return Decision.ERASED;
        if (account.aiChoice() == AiChoice.NO_AI) return Decision.REFUSED;
        return account.status() == Account.Status.BLOCKED ? Decision.BLOCKED : Decision.PERMITTED;
    }
}
