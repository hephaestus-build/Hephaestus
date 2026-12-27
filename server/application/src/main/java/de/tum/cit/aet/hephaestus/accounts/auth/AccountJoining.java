package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

final class AccountJoining {
    private AccountJoining() {}

    enum Ownership {
        EMPTY,
        MISMATCH,
        VERIFIED
    }

    static Ownership ownership(List<PersonIdentity> keys, PersonIdentity verified) {
        if (keys.isEmpty()) return Ownership.EMPTY;
        return keys.contains(verified) ? Ownership.VERIFIED : Ownership.MISMATCH;
    }

    static boolean mayJoin(Account.Status source, Account.Status target) {
        return source == Account.Status.UNCLAIMED
                && (target == Account.Status.ACTIVE || target == Account.Status.BLOCKED);
    }

    record Answers(
            boolean delivery,
            @Nullable AiChoice choice,
            @Nullable Instant at,
            @Nullable String wording,
            @Nullable Instant personalScopeAt) {}

    /**
     * An unclaimed account never signed in, so it never answered the public activity question.
     * The target keeps its public activity answer, status and contact details. Only it can confirm personal scope.
     */
    static Answers answers(Answers source, Answers target) {
        boolean delivery = source.delivery() && target.delivery();
        if (source.at() != null && (target.at() == null || source.at().isAfter(target.at()))) {
            return new Answers(delivery, source.choice(), source.at(), source.wording(), null);
        }
        return new Answers(delivery, target.choice(), target.at(), target.wording(), target.personalScopeAt());
    }

    enum Recovery {
        INCLUDE,
        EXCLUDE,
        CHECK_UNCLAIMED
    }

    static Recovery recovery(long named, long owner, @Nullable Instant recordedLink, Instant restoredLink) {
        if (owner == named) return Recovery.INCLUDE;
        if (recordedLink != null && restoredLink.isAfter(recordedLink)) return Recovery.EXCLUDE;
        return Recovery.CHECK_UNCLAIMED;
    }
}
