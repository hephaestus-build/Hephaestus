package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import de.tum.cit.aet.hephaestus.accounts.account.access.NoticeRequiredException;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
@ConditionalOnServerRole
class ConsentGateInterceptor implements HandlerInterceptor {

    private final ConsentService service;

    ConsentGateInterceptor(ConsentService service) {
        this.service = service;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // An app session or an editor host's session: both name an account, and both owe the current notice.
        Long accountId = SecurityUtils.getCurrentAccountId().orElse(null);
        // Only the API holds the account's application data; the error page and the other roots are not gated.
        String path = ApiPath.relative(request);
        if (accountId == null || path == null || isAllowedBeforeConsent(request.getMethod(), path)) {
            return true;
        }
        if (!service.hasCompletedCurrentNotice(accountId)) {
            throw new NoticeRequiredException();
        }
        return true;
    }

    static boolean isAllowedBeforeConsent(String method, String path) {
        // Public sign-in bootstrap must also work when another account's browser cookie is
        // present. Consent still gates the account's application data after it signs in.
        return (method.equals("GET")
                        && (path.equals("/user")
                                || path.equals("/user/consent")
                                || path.equals("/auth/client/configuration")
                                || path.equals("/auth/dev-login/client")))
                || (method.equals("PUT") && path.equals("/user/consent"))
                || (method.equals("DELETE") && path.equals("/user"))
                || (method.equals("POST")
                        && (path.equals("/auth/logout")
                                || path.equals("/auth/refresh")
                                || path.equals("/auth/dev-login")
                                // An editor host that pairs, refreshes or signs out holds no session of the account.
                                || path.equals("/host/session/refresh")
                                || path.equals("/host/session/logout")
                                || path.equals("/host/pairings")
                                || isHostPairingRedemption(path)
                                // A fault on the notice page itself must still reach the operator.
                                || path.equals("/browser-faults")));
    }

    private static boolean isHostPairingRedemption(String path) {
        String prefix = "/host/pairings/";
        String suffix = "/session";
        return path.startsWith(prefix)
                && path.endsWith(suffix)
                && path.indexOf('/', prefix.length()) == path.length() - suffix.length();
    }
}
