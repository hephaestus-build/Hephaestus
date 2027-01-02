package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The receiver and the claimer must derive the same key without constructing any handlers. */
@Component
final class ProviderEventSubjects {
    private static final Logger log = LoggerFactory.getLogger(ProviderEventSubjects.class);
    private final Map<IntegrationKind, SubjectParser> parsersByKind;

    ProviderEventSubjects(List<SubjectParser> parsers) {
        Map<IntegrationKind, SubjectParser> map = new HashMap<>();
        for (SubjectParser parser : parsers) {
            IntegrationKind kind = parser.kind();
            if (kind == null) {
                throw new IllegalStateException(parser.getClass().getName()
                        + " returned null from kind() — every SubjectParser must declare a kind");
            }
            SubjectParser previous = map.putIfAbsent(kind, parser);
            if (previous != null) {
                throw new IllegalStateException("Duplicate SubjectParser for kind " + kind
                        + ": "
                        + previous.getClass().getName()
                        + " conflicts with "
                        + parser.getClass().getName());
            }
        }
        this.parsersByKind = Map.copyOf(map);
    }

    /**
     * The provider and event of a subject, for logs: {@code github.acme.private-repo.push} becomes {@code github.push}.
     * The middle tokens name an owner, repository, team or channel, so they stay out of collected logs.
     */
    String routeLabel(@Nullable String fullSubject) {
        String kind = kindTag(fullSubject);
        String event = fullSubject == null ? "" : fullSubject.substring(fullSubject.lastIndexOf('.') + 1);
        return event.matches("[A-Za-z0-9_~-]{1,64}") ? kind + "." + event : kind;
    }

    /**
     * The {@link IntegrationKind} that the first token names, ignoring case. Returns {@link Optional#empty()} for null,
     * blank, dot-less, or unknown prefixes.
     */
    Optional<IntegrationKind> toolOf(@Nullable String fullSubject) {
        if (fullSubject == null || fullSubject.isBlank()) {
            return Optional.empty();
        }
        int firstDot = fullSubject.indexOf('.');
        if (firstDot <= 0) {
            return Optional.empty();
        }
        String prefix = fullSubject.substring(0, firstDot);
        return kinds().stream()
                .filter(kind -> kind.name().equalsIgnoreCase(prefix))
                .findFirst();
    }

    String kindTag(@Nullable String subject) {
        return toolOf(subject).map(IntegrationKind::path).orElse("unknown");
    }

    Set<IntegrationKind> kinds() {
        return parsersByKind.keySet();
    }

    boolean supports(IntegrationKind kind) {
        return parsersByKind.containsKey(kind);
    }

    int size() {
        return parsersByKind.size();
    }

    /** Resolve the route even if this server lacks the handler that accepted the event. */
    Optional<EventTypeKey> parse(String fullSubject) {
        SubjectParser parser = toolOf(fullSubject).map(parsersByKind::get).orElse(null);
        if (parser == null) {
            return Optional.empty();
        }
        EventTypeKey key;
        try {
            key = parser.parse(fullSubject);
        } catch (RuntimeException e) {
            // Malformed subject: the parser is the single source of truth for what
            // "well-formed" means per kind. We surface this to the consumer layer at
            // DEBUG since the consumer will already log/handle it via its own error
            // path; double-logging here just creates noise.
            log.debug(
                    "SubjectParser rejected subject: route={}, error={}",
                    routeLabel(fullSubject),
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
        return Optional.ofNullable(key);
    }

    String unhandledEventLabel(IntegrationKind kind, String subject) {
        SubjectParser parser = parsersByKind.get(kind);
        return parser == null ? "other" : parser.unhandledEventLabel(subject.substring(subject.lastIndexOf('.') + 1));
    }
}
