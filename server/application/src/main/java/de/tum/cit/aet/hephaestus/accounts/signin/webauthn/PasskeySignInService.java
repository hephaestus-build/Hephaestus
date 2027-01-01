package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.SignInProviders;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.web.webauthn.management.WebAuthnRelyingPartyOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Opens an existing account with a passkey. It creates no account, provider link or membership. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PasskeySignInService {
    static final String PURPOSE = "SIGN_IN";

    private final PasskeyChallengeStore challenges;
    private final PasskeyAssertions assertions;
    private final PasskeyCredentialRepository credentials;
    private final WebAuthnRelyingPartyOperations operations;
    private final PasskeySessionService sessionLifecycle;
    private final Removals removals;
    private final SignInProviders providers;

    record SignIn(long accountId, HephaestusJwtIssuer.Token token) {}

    @Transactional
    public PasskeyService.PasskeyOptionsDTO options(UUID browser) {
        return challenges.issue(null, browser, PURPOSE, operations.createCredentialRequestOptions(() -> null));
    }

    @Transactional
    public SignIn signIn(String options, String credentialJson, HttpServletRequest request) {
        var credential = assertions.read(credentialJson);
        var handle = credential.getResponse().getUserHandle();
        if (handle == null) throw new PasskeyRequiredException();
        // Read only the id before the lock. Removal or recovery can delete the credential while we wait.
        long accountId = credentials
                .owner(credential.getRawId().toBase64UrlString(), handle.toBase64UrlString())
                .orElseThrow(PasskeyRequiredException::new);
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD_UPDATE)) {
            throw new PasskeyRequiredException();
        }
        assertions.verify(accountId, options, credential);
        if (!providers.hasSignInIdentity(accountId)) throw new PasskeyRequiredException();
        return new SignIn(accountId, sessionLifecycle.signIn(accountId, request));
    }
}
