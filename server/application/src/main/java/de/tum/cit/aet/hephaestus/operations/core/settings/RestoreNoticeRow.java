package de.tum.cit.aet.hephaestus.operations.core.settings;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A restore's notice for one account: the restore, and the restore that the person dismissed, if any. */
record RestoreNoticeRow(
        Instant restoredAt, Instant restorePoint, @Nullable Instant dismissedAt) {}
