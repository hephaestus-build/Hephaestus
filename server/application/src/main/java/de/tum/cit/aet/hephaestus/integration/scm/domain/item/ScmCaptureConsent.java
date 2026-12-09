package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import de.tum.cit.aet.hephaestus.core.SnapshotMemo;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Whether privacy lets a capture export a person's content. A person refuses it who chose No AI, whose identity or
 * account is suppressed, whose account is being or was deleted, or whose identity links conflict. A blocked account is a
 * sign-in state and refuses nothing. A refusing subject of the work refuses the capture; the refusal of anyone else
 * leaves out their own words only. A person who is only named has no words, and only their erasure refuses. The copy
 * receipt for a named person is there for erasure, not for consent.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCaptureConsent {
    private final PersonIdentityResolver identities;
    private final AccountDirectory accounts;
    private final PersonProcessingSuppression suppression;
    private final PersonDataCopyRecorder copies;
    /**
     * Each person's decision, once per read-only snapshot: the record sources of a capture name the same people, and
     * in one snapshot every check reads the same rows.
     */
    private final SnapshotMemo<PersonIdentity, Decision> decisions = new SnapshotMemo<>(Decision.class);

    private enum Decision {
        PERMITTED,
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
        public static Contributor of(User user) {
            var provider = user.getProvider();
            Long providerId = provider.getId();
            if (providerId == null)
                throw new ItemCaptureException(
                        ItemCaptureCode.CAPTURE_FAILED, "Contributor provider identity is unavailable");
            String key = Long.toString(user.getNativeId());
            return new Contributor(
                    new PersonIdentity(providerId, key, null),
                    new PersonCopyIdentity(provider.getType().name(), provider.getServerUrl(), key, null));
        }
    }

    public void require(Collection<User> subjects) {
        requireContributors(subjects.stream().map(Contributor::of).toList());
    }

    /** Refuses the whole capture when one of these subjects, current or retained, refuses. */
    public void requireContributors(Collection<Contributor> subjects) {
        for (Contributor subject : distinct(subjects)) if (!admits(subject)) throw withheld();
    }

    /**
     * For people the record only names, such as an assignee or a merger: their AI choice decides nothing, and their
     * erasure refuses the capture. The record writes their login, so each gets a copy receipt for a later erasure. An
     * identity whose links conflict resolves to no one owner: it gets no receipt, which the receipt check would refuse.
     */
    public void requireNamed(Collection<Contributor> named) {
        for (Contributor person : distinct(named)) {
            var decision = decision(person);
            if (decision == Decision.ERASED) throw withheld();
            if (decision != Decision.CONFLICTED) copies.recordIdentity(person.copy());
        }
    }

    /** Whether AI may read this person's words outside a capture, such as in a label; it records no copy. */
    boolean mayRead(Contributor contributor) {
        return decision(contributor) == Decision.PERMITTED;
    }

    /** Whether a capture may export this person's content; it records a copy when it may. */
    public boolean admits(Contributor contributor) {
        boolean permitted = decision(contributor) == Decision.PERMITTED;
        if (permitted) copies.recordIdentity(contributor.copy());
        return permitted;
    }

    private static Collection<Contributor> distinct(Collection<Contributor> contributors) {
        var distinct = new LinkedHashMap<PersonIdentity, Contributor>();
        contributors.forEach(contributor -> distinct.putIfAbsent(contributor.identity(), contributor));
        return distinct.values();
    }

    private static ItemCaptureException withheld() {
        return new ItemCaptureException(
                ItemCaptureCode.CONSENT_WITHHELD,
                "A person this work depends on has withheld permission to process it");
    }

    private Decision decision(Contributor contributor) {
        return decisions.get(contributor.identity(), () -> decide(contributor.identity()));
    }

    private Decision decide(PersonIdentity identity) {
        if (suppression.isSuppressed(identity.providerId(), identity.subject(), null)) return Decision.ERASED;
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
        if (suppression.isAccountSuppressed(account.id())
                || account.status() == Account.Status.DELETING
                || account.status() == Account.Status.DELETED) return Decision.ERASED;
        return account.aiChoice() == AiChoice.NO_AI ? Decision.REFUSED : Decision.PERMITTED;
    }
}
