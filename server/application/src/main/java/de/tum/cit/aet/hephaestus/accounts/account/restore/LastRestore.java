package de.tum.cit.aet.hephaestus.accounts.account.restore;

import java.time.Instant;

/** The time of the last database restore, and the time of the backup that it brought back. */
record LastRestore(Instant restoredAt, Instant restorePoint) {}
