package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** The exact identity proved by an OAuth callback and the account bound to its link intent. */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class VerifiedAccountClaim {
    private final long claimedAccountId;
    private final long unclaimedAccountId;
    private final PersonIdentity identity;
    private final @Nullable Instant providerAccountCreatedAt;
}
