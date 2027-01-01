package de.tum.cit.aet.hephaestus.accounts.account.restore;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

/** The {@code restoredAt} of the notice that the person saw. A value of an older restore dismisses nothing. */
public record DismissRestoreNoticeRequestDTO(
        @NonNull @NotNull Instant restoredAt) {}
