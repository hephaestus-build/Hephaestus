package de.tum.cit.aet.hephaestus.accounts.account.spi;

import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** What an account keeps about the notice of a database restore (ADR 0140 decision 8). */
public interface AccountRestoreNotices {
    /** Empty for a missing account. It reads the database and not the transaction's cached account. */
    Optional<RestoreNoticeState> findRestoreNoticeState(long accountId);

    /**
     * Records in the caller's transaction that the person dismissed the notice of the restore at {@code restoredAt}. An
     * account that is being erased records nothing, so the purge's cleared value is never written back.
     */
    int dismissRestoreNotice(long accountId, Instant restoredAt);

    /** When the account was created, and the time of the restore whose notice the person dismissed last, if any. */
    record RestoreNoticeState(Instant createdAt, @Nullable Instant dismissedAt) {}
}
