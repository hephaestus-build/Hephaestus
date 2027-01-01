package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubEventType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubResource.Kind;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Builds the event subject, the delivery key and the resources of a GitHub delivery. Subjects have the
 * shape {@code github.<org>.<repo>.<event>} where {@code <org>} and {@code <repo>}
 * are sourced from {@code repository.full_name} (or {@code organization.login} for
 * org-tier events) and {@code <event>} comes from the {@code X-GitHub-Event} header.
 * Missing or blank tokens collapse to the literal {@code ?} placeholder; dots inside
 * any token are rewritten to {@code ~} to preserve the four-segment dot-delimited
 * subject contract.
 *
 * <p>One exception: the {@code repository} lifecycle event is emitted ORG-scoped as
 * {@code github.<owner>.?.repository} (see {@link #read}), which
 * {@link GitHubSubjectParser} re-keys onto the {@code organization.} tier.
 *
 * <p>Dedup keys reuse GitHub's {@code X-GitHub-Delivery} UUID (prefixed with
 * {@code github-}); when the header is absent the key falls back to a SHA-256 hex
 * digest of {@code body || event} truncated to 32 hex characters. The inbox stores
 * each delivery identifier once per workspace.
 */
@Component
public class GitHubSubjectKeyDeriver {

    private final long appId;

    public GitHubSubjectKeyDeriver(GitHubProperties properties) {
        this.appId = properties.app().id();
    }

    private static final String HEADER_EVENT = "X-GitHub-Event";
    private static final String HEADER_DELIVERY = "X-GitHub-Delivery";
    private static final String PLACEHOLDER = "?";
    private static final String SUBJECT_PREFIX = "github.";
    private static final String SERVER = PersonSourceNamespace.GITHUB_DEFAULT_URL;

    /** The events whose {@code deleted} action removes stored words. Their handlers ask GitHub nothing for it. */
    private static final Set<GitHubEventType> DELETING = Set.of(
            GitHubEventType.ISSUES,
            GitHubEventType.ISSUE_COMMENT,
            GitHubEventType.PULL_REQUEST_REVIEW_COMMENT,
            GitHubEventType.REPOSITORY);

    /**
     * A relation can contain two issues. After a transfer the first event of the new issue omits the old
     * issue from the index. The same words now belong to the new issue.
     */
    private static final List<String> ISSUES =
            List.of("/issue", "/changes/new_issue", "/sub_issue", "/parent_issue", "/blocked_issue", "/blocking_issue");

    /** Where a payload names the repository of its work. The issues of a relation can come from two. */
    private static final List<String> REPOSITORIES = List.of(
            "/repository",
            "/changes/new_repository",
            "/sub_issue_repo",
            "/parent_issue_repo",
            "/blocked_issue_repo",
            "/blocking_issue_repo");

    /**
     * Reads the event in a verified payload. A work event can also reach a workspace that connected with a token and
     * monitors the same repository. So the event names the installation that sent it and the work that it is about.
     */
    public VerifiedEvent read(JsonNode payload, Map<String, String> headers) {
        String event = headerCaseInsensitive(headers, HEADER_EVENT);
        String eventSegment = sanitize(event == null || event.isBlank() ? PLACEHOLDER : event);
        JsonNode id = payload.path("installation").path("id");
        String installation = positiveId(id) ? Long.toString(id.asLong()) : null;

        // The three events of an installation keep one order, also when the payload names its organization. GitHub
        // sends
        // each of them once, so a paused workspace admits them all. An uninstall only ends our access and applies at
        // once. The others wait for the resume: a removed repository must not overtake the event that added it.
        var action = installationAction(payload, eventSegment);
        if (action != null) {
            return new VerifiedEvent(
                    SUBJECT_PREFIX + PLACEHOLDER + "." + PLACEHOLDER + "." + eventSegment,
                    new Installation(SERVER, appId, Objects.requireNonNull(installation), null),
                    action == GitHubInstallationAction.Installation.DELETED,
                    true,
                    List.of());
        }

        JsonNode repository = payload.path("repository");
        String organization = payload.path("organization").path("login").asString("");
        String owner =
                repository.isObject() ? repository.path("owner").path("login").asString("") : organization;
        String name = repository.path("name").asString("");

        // An event about the lifecycle of a repository (created, renamed, transferred, …) is about its account. After a
        // rename or a transfer the payload carries the new name, which no workspace monitors yet. So this event and
        // the later ones of the repository would reach nobody. The owner stays the same in a rename.
        // A transfer to another owner reaches the workspaces of the new owner only. The next reconcile finds the
        // repository of the old workspace by the native ID of the connected repository.
        if (GitHubEventType.REPOSITORY.getValue().equals(eventSegment)) {
            if (owner.isEmpty()) owner = organization;
            name = "";
        }

        GitHubEventType type = GitHubEventType.fromString(eventSegment);
        boolean removes = type != null
                && DELETING.contains(type)
                && "deleted".equals(payload.path("action").asString(""));

        return new VerifiedEvent(
                SUBJECT_PREFIX + sanitize(owner) + "." + sanitize(name) + "." + eventSegment,
                installation == null || owner.isEmpty()
                        ? null
                        : new Installation(SERVER, appId, installation, new Work(owner, name.isEmpty() ? null : name)),
                removes,
                items(payload, type, removes));
    }

    private static List<String> items(JsonNode payload, @Nullable GitHubEventType type, boolean removes) {
        var items = new LinkedHashSet<String>();
        // A deletion names only its item, and the issue of a comment. GitHub can restore a repository with its ID, and
        // the deletion of a pinned comment must not end the deletion of its issue.
        if (!removes) {
            REPOSITORIES.forEach(at -> add(items, payload.at(at), Kind.REPOSITORY));
            ISSUES.forEach(at -> add(items, payload.at(at + "/pinned_comment"), Kind.ISSUE_COMMENT));
        }
        ISSUES.forEach(at -> add(items, payload.at(at), Kind.ISSUE));
        if (type == GitHubEventType.ISSUE_COMMENT) add(items, payload.path("comment"), Kind.ISSUE_COMMENT);
        if (type == GitHubEventType.PULL_REQUEST_REVIEW_COMMENT)
            add(items, payload.path("comment"), Kind.REVIEW_COMMENT);
        payload.path("thread").path("comments").forEach(comment -> add(items, comment, Kind.REVIEW_COMMENT));
        return List.copyOf(items);
    }

    private static void add(Set<String> items, JsonNode item, Kind kind) {
        JsonNode id = item.path("id");
        if (positiveId(id)) items.add(kind.withId(id.asLong()).key());
    }

    /**
     * GitHub signs the body, but not X-GitHub-Event. The system-scoped installation handlers must not
     * admit an ordinary work payload whose unsigned header was changed to a control event.
     */
    static @Nullable GitHubInstallationAction installationAction(JsonNode payload, String event) {
        boolean installation = GitHubEventType.INSTALLATION.getValue().equals(event);
        boolean repositories =
                GitHubEventType.INSTALLATION_REPOSITORIES.getValue().equals(event);
        boolean target = GitHubEventType.INSTALLATION_TARGET.getValue().equals(event);
        if (!installation && !repositories && !target) return null;
        JsonNode detail = payload.path("installation");
        String action = payload.path("action").asString("");
        boolean valid = positiveId(detail.path("id"));
        GitHubInstallationAction decoded;
        if (target) {
            decoded = GitHubInstallationAction.InstallationTarget.fromString(action);
            String targetType = payload.path("target_type").asString("");
            valid &= account(payload.path("account"))
                    && decoded != GitHubInstallationAction.InstallationTarget.UNKNOWN
                    && ("User".equals(targetType) || "Organization".equals(targetType));
        } else {
            valid &= account(detail.path("account")) && positiveId(detail.path("app_id"));
            if (installation) {
                decoded = GitHubInstallationAction.Installation.fromString(action);
                valid &= decoded != GitHubInstallationAction.Installation.UNKNOWN;
            } else {
                decoded = GitHubInstallationAction.InstallationRepositories.fromString(action);
                valid &= decoded != GitHubInstallationAction.InstallationRepositories.UNKNOWN
                        && payload.path("repositories_added").isArray()
                        && payload.path("repositories_removed").isArray();
            }
        }
        if (!valid) throw new IllegalArgumentException("Invalid GitHub installation control event");
        return decoded;
    }

    private static boolean account(JsonNode account) {
        return positiveId(account.path("id"))
                && !account.path("login").asString("").isBlank();
    }

    private static boolean positiveId(JsonNode id) {
        return id.isIntegralNumber() && id.canConvertToLong() && id.asLong(0L) > 0;
    }

    public String deriveDedupKey(byte[] body, Map<String, String> headers) {
        String deliveryId = headerCaseInsensitive(headers, HEADER_DELIVERY);
        if (deliveryId != null && !deliveryId.isBlank()) {
            return "github-" + deliveryId;
        }
        String event = headerCaseInsensitive(headers, HEADER_EVENT);
        return "github-" + sha256TruncatedHex(body, event);
    }

    private static String sanitize(String value) {
        if (value == null || value.isEmpty()) return PLACEHOLDER;
        return value.replace('.', '~');
    }

    private static @Nullable String headerCaseInsensitive(@Nullable Map<String, String> headers, String name) {
        if (headers == null) return null;
        String direct = headers.get(name);
        if (direct != null) return direct;
        for (var entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String sha256TruncatedHex(byte[] body, @Nullable String event) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            if (body != null) md.update(body);
            md.update((byte) '|');
            if (event != null) md.update(event.getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(md.digest());
            return hex.length() <= 32 ? hex : hex.substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandated by every JRE — this is unreachable.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
