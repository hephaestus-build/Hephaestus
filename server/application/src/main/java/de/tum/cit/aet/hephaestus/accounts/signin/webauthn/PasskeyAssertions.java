package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.security.web.webauthn.api.AuthenticatorAssertionResponse;
import org.springframework.security.web.webauthn.api.PublicKeyCredential;
import org.springframework.security.web.webauthn.management.RelyingPartyAuthenticationRequest;
import org.springframework.security.web.webauthn.management.WebAuthnRelyingPartyOperations;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;

/** Checks a signed passkey response, for sign-in and for confirmation. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PasskeyAssertions {
    private final PasskeyCredentialRepository credentials;
    private final WebAuthnRelyingPartyOperations operations;
    private final PasskeyJson json;

    public PublicKeyCredential<AuthenticatorAssertionResponse> read(String credentialJson) {
        PublicKeyCredential<AuthenticatorAssertionResponse> credential =
                json.read(credentialJson, new TypeReference<>() {});
        if (credential == null || credential.getResponse() == null || credential.getRawId() == null) {
            throw new PasskeyRequiredException();
        }
        return credential;
    }

    /** Returns the id of the credential that signed. The caller holds the account lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String verify(
            Long accountId, String options, PublicKeyCredential<AuthenticatorAssertionResponse> credential) {
        PasskeyCredential row = credentials
                .findById(credential.getRawId().toBase64UrlString())
                .orElseThrow(PasskeyRequiredException::new);
        if (!Objects.equals(row.getAccount().getId(), accountId)) {
            throw new PasskeyRequiredException();
        }
        var user =
                operations.authenticate(new RelyingPartyAuthenticationRequest(json.readRequest(options), credential));
        if (!user.getName().equals(accountId.toString())) {
            throw new PasskeyRequiredException();
        }
        return row.getId();
    }
}
