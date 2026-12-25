package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Installation;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Work;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventHeaders;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongFunction;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Builds the event subject, the delivery key and the stored headers of a GitHub delivery. Subjects have the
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

    private static final String HEADER_EVENT = "X-GitHub-Event";
    private static final String HEADER_DELIVERY = "X-GitHub-Delivery";
    private static final String PLACEHOLDER = "?";
    private static final String SUBJECT_PREFIX = "github.";
    private static final String SERVER = PersonSourceNamespace.GITHUB_DEFAULT_URL;

    /** The installation that sent the event, as the inbox stores it. The key never changes. */
    public static final String INSTALLATION_ID = "Hephaestus-GitHub-Installation-Id";

    /** The events whose {@code deleted} action removes stored words. Their handlers ask GitHub nothing for it. */
    private static final Set<GitHubEventType> DELETING = Set.of(
            GitHubEventType.ISSUES,
            GitHubEventType.ISSUE_COMMENT,
            GitHubEventType.PULL_REQUEST_REVIEW_COMMENT,
            GitHubEventType.REPOSITORY);

    /** Where a payload has a whole issue. A relation and a transfer have two. */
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
        var stored = new HashMap<String, String>();
        if (installation != null) stored.put(INSTALLATION_ID, installation);

        // The three events of an installation keep one order, also when the payload names its organization.
        if (isInstallationControl(payload, eventSegment)) {
            return new VerifiedEvent(
                    SUBJECT_PREFIX + PLACEHOLDER + "." + PLACEHOLDER + "." + eventSegment,
                    new Installation(SERVER, Objects.requireNonNull(installation), null),
                    false,
                    stored);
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
        // repository of the old workspace by RepositoryToMonitor.nativeId.
        if (GitHubEventType.REPOSITORY.getValue().equals(eventSegment)) {
            if (owner.isEmpty()) owner = organization;
            name = "";
        }

        GitHubEventType type = GitHubEventType.fromString(eventSegment);
        boolean removes = type != null
                && DELETING.contains(type)
                && "deleted".equals(payload.path("action").asString(""));
        String items = items(payload, type, removes);
        if (!items.isEmpty()) stored.put(GitHubEventHeaders.ITEMS, items);

        return new VerifiedEvent(
                SUBJECT_PREFIX + sanitize(owner) + "." + sanitize(name) + "." + eventSegment,
                installation == null || owner.isEmpty()
                        ? null
                        : new Installation(SERVER, installation, new Work(owner, name.isEmpty() ? null : name)),
                removes,
                stored);
    }

    private static String items(JsonNode payload, @Nullable GitHubEventType type, boolean removes) {
        var items = new LinkedHashSet<String>();
        // A deletion names only its item, and the issue of a comment. GitHub can restore a repository with its ID, and
        // the deletion of a pinned comment must not end the deletion of its issue.
        if (!removes) {
            REPOSITORIES.forEach(at -> add(items, payload.at(at), GitHubEventHeaders::repository));
            ISSUES.forEach(at -> add(items, payload.at(at + "/pinned_comment"), GitHubEventHeaders::issueComment));
        }
        ISSUES.forEach(at -> add(items, payload.at(at), GitHubEventHeaders::issue));
        if (type == GitHubEventType.ISSUE_COMMENT)
            add(items, payload.path("comment"), GitHubEventHeaders::issueComment);
        if (type == GitHubEventType.PULL_REQUEST_REVIEW_COMMENT)
            add(items, payload.path("comment"), GitHubEventHeaders::reviewComment);
        payload.path("thread")
                .path("comments")
                .forEach(comment -> add(items, comment, GitHubEventHeaders::reviewComment));
        return String.join(",", items);
    }

    private static void add(Set<String> items, JsonNode item, LongFunction<String> name) {
        JsonNode id = item.path("id");
        if (positiveId(id)) items.add(name.apply(id.asLong()));
    }

    /**
     * GitHub signs the body, but not X-GitHub-Event. The system-scoped installation handlers must not
     * admit an ordinary work payload whose unsigned header was changed to a control event.
     */
    private static boolean isInstallationControl(JsonNode payload, String event) {
        boolean installation = GitHubEventType.INSTALLATION.getValue().equals(event);
        boolean repositories =
                GitHubEventType.INSTALLATION_REPOSITORIES.getValue().equals(event);
        boolean target = GitHubEventType.INSTALLATION_TARGET.getValue().equals(event);
        if (!installation && !repositories && !target) return false;
        JsonNode detail = payload.path("installation");
        String action = payload.path("action").asString("");
        boolean valid = positiveId(detail.path("id"));
        if (target) {
            String targetType = payload.path("target_type").asString("");
            valid &= account(payload.path("account"))
                    && GitHubInstallationAction.InstallationTarget.fromString(action)
                            != GitHubInstallationAction.InstallationTarget.UNKNOWN
                    && ("User".equals(targetType) || "Organization".equals(targetType));
        } else {
            valid &= account(detail.path("account")) && positiveId(detail.path("app_id"));
            if (installation) {
                valid &= GitHubInstallationAction.Installation.fromString(action)
                        != GitHubInstallationAction.Installation.UNKNOWN;
            } else {
                valid &= GitHubInstallationAction.InstallationRepositories.fromString(action)
                                != GitHubInstallationAction.InstallationRepositories.UNKNOWN
                        && payload.path("repositories_added").isArray()
                        && payload.path("repositories_removed").isArray();
            }
        }
        if (!valid) throw new IllegalArgumentException("Invalid GitHub installation control event");
        return true;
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
