package de.tum.cit.aet.hephaestus.accounts.core.auth.webauthn;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PasskeyErasureAdapter implements AccountErasureContributor {
    private final AccountRepository accounts;
    private final PasskeyCredentialRepository credentials;
    private final PasskeyChallengeRepository challenges;
    private final PasskeyRecoveryCodeRepository recoveryCodes;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        challenges.deleteByAccountId(accountId);
        recoveryCodes.deleteByAccountId(accountId);
        credentials.deleteByAccountId(accountId);
        accounts.findById(accountId).ifPresent(a -> {
            a.setPasskeyUserHandle(null);
            a.setPasskeyProtectionEnabled(false);
            a.setPasskeyRecoveryRequired(false);
        });
    }
}
