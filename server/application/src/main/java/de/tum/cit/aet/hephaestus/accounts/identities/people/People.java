package de.tum.cit.aet.hephaestus.accounts.identities.people;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Reads account details for one person or a set of people. */
public interface People {
    /** This can return the transaction's cached account. After a lock or fence, read consent again from the row. */
    Optional<AccountView> find(long accountId);

    /** Returns the same details by ID. An unknown ID has no entry. */
    Map<Long, AccountView> findAll(Collection<Long> accountIds);

    /** Reads the role from the database row. Empty for an account that is not active, because it cannot act. */
    Optional<Boolean> activeInstanceAdmin(long accountId);

    /** The time zone of a developer who chose none, or whose choice this runtime does not know. */
    ZoneId DEFAULT_TIME_ZONE = ZoneOffset.UTC;

    /** The time zone the account chose, when this runtime knows it. */
    Optional<ZoneId> timeZone(long accountId);

    record AccountView(
            long id,
            Account.Status status,
            String displayName,
            @Nullable AiChoice aiChoice,
            @Nullable Instant aiChoiceAt,
            boolean feedbackDeliveryEnabled) {

        /** Whether the account may act now: it is not suspended, blocked, unclaimed or being erased. */
        public boolean active() {
            return status == Account.Status.ACTIVE;
        }

        /** Whether the account is in its erasure cooldown or already erased, so nothing may name it any more. */
        public boolean erased() {
            return status == Account.Status.DELETING || status == Account.Status.DELETED;
        }
    }
}
