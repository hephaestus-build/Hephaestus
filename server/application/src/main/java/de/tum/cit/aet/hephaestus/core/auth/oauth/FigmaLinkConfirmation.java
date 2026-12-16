package de.tum.cit.aet.hephaestus.core.auth.oauth;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A single-use display message. The session carries no authentication or OAuth credentials. */
public final class FigmaLinkConfirmation {
    private static final String KEY = FigmaLinkConfirmation.class.getName();
    private static final int TTL_SECONDS = 60;
    private final long account;
    private final String subject;
    private final String handle;
    private final Instant expires;

    private FigmaLinkConfirmation(long account, FigmaPrincipal user, Instant now) {
        this.account = account;
        this.subject = user.getName();
        this.handle = user.confirmation;
        this.expires = now.plusSeconds(TTL_SECONDS);
    }

    static void save(HttpServletRequest request, long account, FigmaPrincipal user, Instant now) {
        var session = request.getSession();
        request.changeSessionId();
        session.setMaxInactiveInterval(TTL_SECONDS);
        session.setAttribute(KEY, new FigmaLinkConfirmation(account, user, now));
    }

    public static @Nullable String take(HttpServletRequest request, long account, String subject, Instant now) {
        var session = request.getSession(false);
        if (session == null) return null;
        synchronized (session) {
            try {
                if (!(session.getAttribute(KEY) instanceof FigmaLinkConfirmation message)) return null;
                session.invalidate();
                return message.account == account && message.subject.equals(subject) && now.isBefore(message.expires)
                        ? message.handle
                        : null;
            } catch (IllegalStateException expired) {
                return null;
            }
        }
    }
}
