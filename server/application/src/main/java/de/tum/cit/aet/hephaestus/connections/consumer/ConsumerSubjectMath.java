package de.tum.cit.aet.hephaestus.connections.consumer;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Pure subject helpers for inbox consumers. GitHub uses scoped wildcard filters such as
 * {@code github.owner.repo.>}; GitLab uses per-connection filters {@code gitlab.?connection.<connectionId>.>}; Slack Events API callbacks use per-workspace filters
 * {@code slack.<team>.>} (Slack interactivity/button postbacks stay on the separate signed HTTP
 * endpoint); Outline change notifications use per-subscription filters {@code outline.<subscriptionId>.>}.
 *
 * <p>{@link #kindFromSubjectPrefix(String)} is the single source of truth for provider inbox-subject routing. It
 * lists the kinds that publish to provider inbox (GitHub, GitLab, Slack, Outline) and never calls
 * {@link IntegrationKind#valueOf(String)} on subject-derived input.
 *
 * @see de.tum.cit.aet.hephaestus.connections.webhook.IntegrationKindRouting the HTTP-path router
 */
public final class ConsumerSubjectMath {

    private static final Set<String> INSTALLATION_CONTROL_EVENTS =
            Set.of("installation", "installation_repositories", "installation_target");

    /** Control events can create or repair a connection; work events must pass its ACTIVE admission fence. */
    public static boolean isInstallationControlSubject(String subject) {
        int event = subject.lastIndexOf('.');
        return subject.startsWith("github.")
                && event >= 0
                && INSTALLATION_CONTROL_EVENTS.contains(subject.substring(event + 1));
    }

    /**
     * The subject of a provider's notice that its app was removed or its token revoked, as a regular expression that Java
     * and PostgreSQL read alike. A pause must not hold it back: the notice erases data and never adds any.
     */
    static final String REMOVAL_NOTICE = "^slack[.][^.]+[.]workspace[.](app_uninstalled|tokens_revoked)$";

    private static final Pattern REMOVAL_NOTICE_SUBJECT = Pattern.compile(REMOVAL_NOTICE);

    public static boolean isRemovalNotice(String subject) {
        return REMOVAL_NOTICE_SUBJECT.matcher(subject).matches();
    }

    /** Subject-prefix allow-list — the kinds that publish to provider inbox. */
    private static final Map<String, IntegrationKind> PREFIX_TO_KIND = Map.of(
            "github",
            IntegrationKind.GITHUB,
            "gitlab",
            IntegrationKind.GITLAB,
            "slack",
            IntegrationKind.SLACK,
            "outline",
            IntegrationKind.OUTLINE);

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
     * Wildcard subject filter that matches every installation-level event for the given
     * {@link IntegrationKind}. Only GitHub publishes installation events today; the kind
     * stays a parameter so the SPI signature remains vendor-neutral.
     *
     * @return the subject e.g. {@code github.?.?.>}
     * @throws UnsupportedOperationException if {@code kind} has no installation semantics
     */
    public static String installationAwareSubjectFilter(@Nullable IntegrationKind kind) {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        return switch (kind) {
            case GITHUB -> buildSubjectPrefix("github", "?/?") + ".>";
            case GITLAB, SLACK, OUTLINE, FIGMA ->
                throw new UnsupportedOperationException("Installation-aware subject filter not yet supported for kind="
                        + kind + " (only GITHUB publishes installation events today)");
        };
    }

    /**
     * Resolves the provider inbox name for an {@link IntegrationKind}; a null kind returns
     * {@link Optional#empty()} so callers can short-circuit on the path.
     */
    public static Optional<String> streamNameFor(@Nullable IntegrationKind kind) {
        if (kind == null) {
            return Optional.empty();
        }
        return switch (kind) {
            case GITHUB -> Optional.of("github");
            case GITLAB -> Optional.of("gitlab");
            case OUTLINE -> Optional.of("outline");
            case SLACK -> Optional.of("slack");
            case FIGMA -> Optional.empty();
        };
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
     * Explicit allow-list mapping of subject prefix → {@link IntegrationKind}. Returns
     * {@link Optional#empty()} for null, blank, dot-less, or unknown prefixes.
     */
    public static Optional<IntegrationKind> kindFromSubjectPrefix(@Nullable String fullSubject) {
        if (fullSubject == null || fullSubject.isBlank()) {
            return Optional.empty();
        }
        int firstDot = fullSubject.indexOf('.');
        if (firstDot <= 0) {
            return Optional.empty();
        }
        String prefix = fullSubject.substring(0, firstDot).toLowerCase(Locale.ROOT);
        return Optional.ofNullable(PREFIX_TO_KIND.get(prefix));
    }

    /**
     * The {@code <base>-} prefix used by the durable name builders. The prefix alone does not
     * establish ownership: another deployment's base can start with it.
     */
    public static String durablePrefix(String baseConsumerName) {
        if (baseConsumerName == null || baseConsumerName.isBlank()) {
            throw new IllegalArgumentException("Base consumer name cannot be null or blank.");
        }
        return baseConsumerName + "-";
    }

    /**
     * Builds the durable consumer name for one scope and stream: {@code <base>-scope-<scopeId>-<stream>}.
     */
    public static String scopeConsumerName(@Nullable String baseConsumerName, long scopeId, String streamName) {
        if (baseConsumerName == null) {
            throw new IllegalArgumentException("baseConsumerName must not be null");
        }
        if (streamName.isBlank()) {
            throw new IllegalArgumentException("Stream name cannot be blank.");
        }
        return durablePrefix(baseConsumerName) + "scope-" + scopeId + "-" + streamName;
    }

    /**
     * Matches names this deployment creates, including durables with no current workspace or puller.
     * Obsolete names and nested deployment bases do not belong to its current consumer fleet.
     */
    public static boolean isDeploymentConsumerName(String baseConsumerName, String streamName, String consumerName) {
        if ("github".equals(streamName) && consumerName.equals(installationConsumerName(baseConsumerName))) {
            return true;
        }
        String prefix = durablePrefix(baseConsumerName) + "scope-";
        String suffix = "-" + streamName;
        if (!consumerName.startsWith(prefix)
                || !consumerName.endsWith(suffix)
                || consumerName.length() <= prefix.length() + suffix.length()) {
            return false;
        }
        String scopeId = consumerName.substring(prefix.length(), consumerName.length() - suffix.length());
        try {
            return consumerName.equals(scopeConsumerName(baseConsumerName, Long.parseLong(scopeId), streamName));
        } catch (NumberFormatException invalidScopeId) {
            return false;
        }
    }

    /**
     * Builds the durable consumer name for the installation-wide consumer. Format:
     * {@code <base>-installation}.
     */
    public static String installationConsumerName(String baseConsumerName) {
        return durablePrefix(baseConsumerName) + "installation";
    }
}
