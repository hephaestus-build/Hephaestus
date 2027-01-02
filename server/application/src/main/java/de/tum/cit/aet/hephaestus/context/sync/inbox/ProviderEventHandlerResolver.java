package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pure-function dispatcher: event subject → {@link EventHandler}.
 *
 * <p>Splits the routing problem into three independent steps:
 * <ol>
 *   <li>Map subject prefix → {@link IntegrationKind} via {@link
 *       ProviderEventSubjects#toolOf(String)}, which answers
 *       empty for a prefix that names no kind.</li>
 *   <li>Hand the full subject to that kind's registered {@link SubjectParser} to obtain
 *       an {@link EventTypeKey}.</li>
 *   <li>Look the key up in the {@link ProviderEventHandlerRegistry}.</li>
 * </ol>
 *
 * <p>Each step short-circuits to {@link Optional#empty()} on miss; the framework
 * declines unsupported arrivals and keeps accepted events for a server that supports them. The
 * dispatcher itself performs NO I/O beyond the eventual handler invocation, so it
 * remains a fast, unit-testable function suitable for tight loops and benchmarks.
 *
 * <p><b>Construction-time validation.</b> Two {@link SubjectParser} beans for the same
 * {@link IntegrationKind} are a fatal configuration error (we cannot pick a winner
 * deterministically). This matches the registry's duplicate-key policy.
 */
@Component
public class ProviderEventHandlerResolver {

    private static final Logger log = LoggerFactory.getLogger(ProviderEventHandlerResolver.class);

    private final ProviderEventHandlerRegistry registry;
    private final ProviderEventSubjects subjects;

    ProviderEventHandlerResolver(ProviderEventHandlerRegistry registry, ProviderEventSubjects subjects) {
        this.registry = registry;
        this.subjects = subjects;
        log.info(
                "ProviderEventHandlerResolver configured: {} subject parser(s), {} handler(s)",
                subjects.size(),
                registry.handlerCount());
    }

    /** A handler also needs the parser for its provider. */
    List<EventTypeKey> claimableKeys() {
        return registry.enabledKeys().stream()
                .filter(key -> subjects.supports(key.kind()))
                .toList();
    }

    /**
     * Look up the handler that owns the given subject. Returns empty if any link in the
     * chain (prefix → kind → key → handler) is missing.
     */
    public Optional<EventHandler> dispatch(String fullSubject) {
        return parse(fullSubject).flatMap(registry::resolve).filter(EventHandler::isEnabled);
    }

    /** The event that the subject names, also one without a handler. Empty for a malformed subject. */
    public Optional<EventTypeKey> parse(String subject) {
        return subjects.parse(subject);
    }

    public String unhandledEventLabel(IntegrationKind kind, String subject) {
        return subjects.unhandledEventLabel(kind, subject);
    }

    String routeLabel(String subject) {
        return subjects.routeLabel(subject);
    }

    boolean supports(IntegrationKind kind) {
        return subjects.supports(kind);
    }

    /** Number of {@link SubjectParser} bindings — one per registered kind. */
    public int parserCount() {
        return subjects.size();
    }
}
