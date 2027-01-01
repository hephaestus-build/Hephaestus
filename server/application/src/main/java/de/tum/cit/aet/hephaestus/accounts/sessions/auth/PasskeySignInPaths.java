package de.tum.cit.aet.hephaestus.accounts.sessions.auth;

import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import org.springframework.http.HttpMethod;
import org.springframework.modulith.NamedInterface;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** Both requests establish identity independently of any old access cookie. */
@NamedInterface("passkey-sign-in")
public final class PasskeySignInPaths {
    public static final String OPTIONS = "/auth/passkey/options";
    public static final String SIGN_IN = "/auth/passkey";
    public static final RequestMatcher MATCHER = new OrRequestMatcher(
            ApiPath.matchers().matcher(HttpMethod.POST, OPTIONS),
            ApiPath.matchers().matcher(HttpMethod.POST, SIGN_IN));

    private PasskeySignInPaths() {}
}
