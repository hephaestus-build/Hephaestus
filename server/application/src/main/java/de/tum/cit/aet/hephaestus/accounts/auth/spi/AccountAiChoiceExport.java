package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The account's own AI choice only; no workspace configuration or another member's data. */
public interface AccountAiChoiceExport {
    @Nullable
    Choice choice(long accountId);

    /** @param wordingVersion the version of the wording that the person saw; {@code null} when it was not recorded */
    record Choice(
            String aiChoice, Instant updatedAt, @Nullable String wordingVersion) {}
}
