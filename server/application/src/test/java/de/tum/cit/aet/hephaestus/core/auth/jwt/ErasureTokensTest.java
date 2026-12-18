package de.tum.cit.aet.hephaestus.core.auth.jwt;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.core.privacy.ErasureTokens;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ErasureTokensTest extends BaseUnitTest {
    @Test
    void shouldRevokeEveryTokenOfTheErasedAccountWithTheDeletionReason() {
        var repository = mock(IssuedJwtRepository.class);
        doCallRealMethod().when(repository).revokeForErasure(47L);
        ErasureTokens tokens = repository;

        tokens.revokeForErasure(47L);

        verify(repository)
                .revokeAllForAccount(eq(47L), any(Instant.class), eq(IssuedJwt.RevokedReason.ACCOUNT_DELETED));
    }
}
