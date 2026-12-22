package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Pure subject helpers for inbox consumers. GitHub uses scoped wildcard filters such as
 * {@code github.owner.repo.>}; GitLab uses per-connection filters {@code gitlab.?connection.<connectionId>.>}; Slack Events API callbacks use per-workspace filters
 * {@code slack.<team>.>} (Slack interactivity/button postbacks stay on the separate signed HTTP
 * endpoint); Outline change notifications use per-subscription filters {@code outline.<subscriptionId>.>}.
 *
 * <p>{@link #kindFromSubjectPrefix(String)} is the single source of truth for provider inbox-subject routing. The first
 * token of a subject is the lower-case name of its {@link IntegrationKind}.
 */
public final class ConsumerSubjectMath {

    private ConsumerSubjectMath() {}

    /** provider inbox '*' matches one token; a final '>' matches one or more tokens. */
    public static boolean matchesFilter(String filter, String subject) {
        String[] pattern = filter.split("\\.", -1);
        String[] tokens = subject.split("\\.", -1);
        for (int index = 0; index < pattern.length; index++) {
            if (index >= tokens.length) return false;
            if (">".equals(pattern[index])) return index == pattern.length - 1;
            if (!"*".equals(pattern[index]) && !pattern[index].equals(tokens[index])) return false;
        }
        return pattern.length == tokens.length;
    }

    // Subject prefix construction (publisher-mirror)

    /**
     * Builds the event subject prefix for a GitHub repository identifier: {@code owner/repo} → {@code github.owner.repo}
     * (exactly 2 parts). Dots in either segment are sanitized to {@code ~} so the provider inbox token grammar holds. GitLab
     * subjects carry the connection, not a path: see {@link #connectionFilter}.
     */
    public static String buildSubjectPrefix(String streamName, String nameWithOwner) {
        if (streamName == null || streamName.trim().isEmpty()) {
            throw new IllegalArgumentException("Stream name cannot be null or empty.");
        }
        if (nameWithOwner == null || nameWithOwner.trim().isEmpty()) {
            throw new IllegalArgumentException("Repository identifier cannot be null or empty.");
        }

        String sanitized = nameWithOwner.trim().replace(".", "~");
        String[] parts = sanitized.split("/", -1);
        if (Arrays.stream(parts).anyMatch(String::isBlank)) {
            throw new IllegalArgumentException(String.format(
                    "Invalid repository format: '%s'. Empty path segments are not allowed.", nameWithOwner));
        }

        if (parts.length != 2) {
            throw new IllegalArgumentException(String.format(
                    "Invalid repository format: '%s'. Expected format 'owner/repository'.", nameWithOwner));
        }
        return streamName + "." + parts[0] + "." + parts[1];
    }

    // Wildcard subject filters

    /**
     * Wildcard subject filter that matches every event for a single repository.
     *
     * @param streamName    the provider inbox name
     * @param nameWithOwner repository identifier in {@code owner/repo}
     * @return a subject like {@code github.owner.repo.>}
     */
    public static String repositoryFilter(String streamName, String nameWithOwner) {
        return buildSubjectPrefix(streamName, nameWithOwner) + ".>";
    }

    /**
     * Wildcard subject filter that matches every org-level event. Org events use the literal
     * {@code ?} placeholder where a repository would otherwise sit.
     *
     * @param streamName the provider inbox name
     * @param owner      the organization login
     * @return a subject like {@code github.owner.?.>}
     */
    public static String organizationFilter(String streamName, String owner) {
        return buildSubjectPrefix(streamName, owner + "/?") + ".>";
    }

    /**
     * Filter for every delivery a connection's own hook authenticated, published by the receiver as
     * {@code <stream>.?connection.<connectionId>.<event>}. The token can never be derived from a payload path.
     */
    public static String connectionFilter(String streamName, long connectionId) {
        if (streamName == null || streamName.isBlank()) {
            throw new IllegalArgumentException("Stream name cannot be null or empty.");
        }
        return streamName + ".?connection." + connectionId + ".>";
    }

    /**
     * Wildcard subject filter matching every event for a single subscription-scoped stream. Format:
     * {@code <stream>.<subscriptionId>.>}. Used by the documentation family (Outline today), where a
     * workspace subscribes to exactly one change-notification subscription whose id is a dot-free UUID.
     */
    public static String subscriptionFilter(String streamName, String subscriptionId) {
        if (streamName == null || streamName.isBlank()) {
            throw new IllegalArgumentException("Stream name cannot be null or empty.");
        }
        if (subscriptionId == null || subscriptionId.isBlank()) {
            throw new IllegalArgumentException("Subscription id cannot be null or empty.");
        }
        return streamName + "." + subscriptionId.trim() + ".>";
    }

    /**
     * Wildcard subject filter that matches every event for one messaging-team tenant:
     * {@code <stream>.<team>.>}. Dots in the team id are replaced with {@code ~}, matching the
     * publish-side sanitisation of the messaging subject derivers so the filter and the published
     * subject always agree.
     *
     * @param streamName the provider inbox name (e.g. {@code slack})
     * @param teamId     the vendor team id from the workspace's connection config
     * @return a subject like {@code slack.T0ABC123.>}
     */
    public static String teamFilter(String streamName, String teamId) {
        if (streamName == null || streamName.isBlank()) {
            throw new IllegalArgumentException("Stream name cannot be null or empty.");
        }
        if (teamId == null || teamId.isBlank()) {
            throw new IllegalArgumentException("Team id cannot be null or empty.");
        }
        return streamName + "." + teamId.trim().replace('.', '~') + ".>";
    }

    // Subject → kind

    /**
     * The provider and event of a subject, for logs: {@code github.acme.private-repo.push} becomes {@code github.push}.
     * The middle tokens name an owner, repository, team or channel, so they stay out of collected logs.
     */
    public static String routeLabel(@Nullable String fullSubject) {
        String kind = kindFromSubjectPrefix(fullSubject)
                .map(k -> k.name().toLowerCase(Locale.ROOT))
                .orElse("unknown");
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
