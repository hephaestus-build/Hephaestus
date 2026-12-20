package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptJwt;
import org.springframework.security.core.Authentication;

/** Signs a request in as a job for tests outside this package. Production code makes this token only after a check. */
public final class JobTokens {
    private JobTokens() {}

    public static Authentication signedIn(AttemptJwt token) {
        return new JobTokenAuthentication(ProxyIdentity.of(token), token.scopes());
    }
}
