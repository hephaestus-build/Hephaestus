package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectParser;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The receiver and the claimer must derive the same key without constructing any handlers. */
@Component
final class ProviderEventSubjects {
    private static final Logger log = LoggerFactory.getLogger(ProviderEventSubjects.class);
    private final Map<IntegrationKind, SubjectParser> parsersByKind;

    ProviderEventSubjects(List<SubjectParser> parsers) {
        Map<IntegrationKind, SubjectParser> map = new EnumMap<>(IntegrationKind.class);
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

    boolean supports(IntegrationKind kind) {
        return parsersByKind.containsKey(kind);
    }

    int size() {
        return parsersByKind.size();
    }

    /** Resolve the route even if this server lacks the handler that accepted the event. */
    Optional<EventTypeKey> parse(String fullSubject) {
        Optional<IntegrationKind> kind = ConsumerSubjectMath.kindFromSubjectPrefix(fullSubject);
        if (kind.isEmpty()) {
            return Optional.empty();
        }
        SubjectParser parser = parsersByKind.get(kind.get());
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
                    ConsumerSubjectMath.routeLabel(fullSubject),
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
