package de.tum.cit.aet.hephaestus.accounts.signin.audit;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Transactional sink for {@link AuthEvent} rows. Separate bean (not a method on
 * {@link AuthEventLogger}) so the selected transaction boundary is honoured. Event construction
 * stays the same for an independent audit and an audit that commits with its owning operation.
 */
@ConditionalOnServerRole
@Component
public class AccountAuthEventWriter implements AuthEventWriter {

    private static final Logger log = LoggerFactory.getLogger(AuthEventWriter.class);

    private final AuthEventRepository repository;
    private final AuthEventSequence sequence;
    private final Counter auditWriteFailed;
    private final Clock clock;

    public AccountAuthEventWriter(
            AuthEventRepository repository, AuthEventSequence sequence, MeterRegistry registry, Clock clock) {
        this.repository = repository;
        this.sequence = sequence;
        this.auditWriteFailed = Counter.builder(CoreMetrics.AUTH_AUDIT_WRITE_FAILED)
                .description(
                        "Auth-audit persist failures in AuthEventWriter (the sequence value was already consumed → "
                                + "a permanent gap in auth_event.id). An independent audit is swallowed so it never "
                                + "breaks the request; a Settings sign-out whose audit fails is refused instead. A "
                                + "nonzero rate means the trail is losing events or people cannot sign out sessions.")
                .register(registry);
        this.clock = clock;
    }

    /** @return whether persistence succeeded; the transaction proxy still has to commit before returning to the caller */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Override
    public boolean write(AuthEventData data) {
        return persist(data);
    }

    /** Stages the event atomically with its owning operation; the caller owns the commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public boolean writeInCurrentTransaction(AuthEventData data) {
        return persist(data, false);
    }

    /**
     * Stages the event like {@link #writeInCurrentTransaction} and inserts it now, not at the commit, so a failed
     * insert is counted here and the caller can refuse its operation with its own answer.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public boolean writeNowInCurrentTransaction(AuthEventData data) {
        return persist(data, true);
    }

    private boolean persist(AuthEventData data) {
        return persist(data, false);
    }

    private boolean persist(AuthEventData data, boolean now) {
        try {
            StoredAuthEvent event =
                    StoredAuthEvent.create(data, sequence.next(), clock.instant(), captureIp(), captureUserAgent());
            if (now) {
                repository.saveAndFlush(event);
            } else {
                repository.save(event);
            }
            return true;
        } catch (RuntimeException e) {
            auditWriteFailed.increment();
            log.warn("auth.audit: failed to persist {} event", data.type(), e);
            return false;
        }
    }

    @Nullable
    private static String captureIp() {
        HttpServletRequest req = currentRequest();
        return req == null ? null : req.getRemoteAddr();
    }

    @Nullable
    private static String captureUserAgent() {
        HttpServletRequest req = currentRequest();
        if (req == null) {
            return null;
        }
        String ua = req.getHeader("User-Agent");
        return (ua != null && ua.length() > 512) ? ua.substring(0, 512) : ua;
    }

    @Nullable
    private static HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }
}
