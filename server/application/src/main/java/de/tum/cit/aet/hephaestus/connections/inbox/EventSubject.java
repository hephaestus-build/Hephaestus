package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Arrays;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Reads the provider and the event of a stored subject. {@link #kindFromSubjectPrefix(String)} is the single source of
 * truth for the provider: the first token of a subject is the lower-case name of its {@link IntegrationKind}.
 */
public final class EventSubject {

    private EventSubject() {}

    /**
     * The provider and event of a subject, for logs: {@code github.acme.private-repo.push} becomes {@code github.push}.
     * The middle tokens name an owner, repository, team or channel, so they stay out of collected logs.
     */
    public static String routeLabel(@Nullable String fullSubject) {
        String kind =
                kindFromSubjectPrefix(fullSubject).map(IntegrationKind::path).orElse("unknown");
        String event = fullSubject == null ? "" : fullSubject.substring(fullSubject.lastIndexOf('.') + 1);
        return event.matches("[A-Za-z0-9_~-]{1,64}") ? kind + "." + event : kind;
    }

    /**
     * The {@link IntegrationKind} that the first token names, ignoring case. Returns {@link Optional#empty()} for null,
     * blank, dot-less, or unknown prefixes.
     */
    public static Optional<IntegrationKind> kindFromSubjectPrefix(@Nullable String fullSubject) {
        if (fullSubject == null || fullSubject.isBlank()) {
            return Optional.empty();
        }
        int firstDot = fullSubject.indexOf('.');
        if (firstDot <= 0) {
            return Optional.empty();
        }
        String prefix = fullSubject.substring(0, firstDot);
        return Arrays.stream(IntegrationKind.values())
                .filter(kind -> kind.name().equalsIgnoreCase(prefix))
                .findFirst();
    }
}
