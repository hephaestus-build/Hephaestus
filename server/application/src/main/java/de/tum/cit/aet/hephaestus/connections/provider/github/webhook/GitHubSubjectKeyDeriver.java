package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * GitHub adapter for {@link SubjectKeyDeriver}. Produces provider event subjects of the
 * shape {@code github.<org>.<repo>.<event>} where {@code <org>} and {@code <repo>}
 * are sourced from {@code repository.full_name} (or {@code organization.login} for
 * org-tier events) and {@code <event>} comes from the {@code X-GitHub-Event} header.
 * Missing or blank tokens collapse to the literal {@code ?} placeholder; dots inside
 * any token are rewritten to {@code ~} to preserve the four-segment dot-delimited
 * subject contract.
 *
 * <p>One exception: the {@code repository} lifecycle event is emitted ORG-scoped as
 * {@code github.<owner>.?.repository} (see {@link #deriveSubject}), which
 * {@link GitHubSubjectParser} re-keys onto the {@code organization.} tier.
 *
 * <p>Dedup keys reuse GitHub's {@code X-GitHub-Delivery} UUID (prefixed with
 * {@code github-}); when the header is absent the key falls back to a SHA-256 hex
 * digest of {@code body || event} truncated to 32 hex characters. The inbox stores
 * each delivery identifier once per workspace.
 */
@Component
public class GitHubSubjectKeyDeriver implements SubjectKeyDeriver {

    private static final String HEADER_EVENT = "X-GitHub-Event";
    private static final String HEADER_DELIVERY = "X-GitHub-Delivery";
    private static final String PLACEHOLDER = "?";
    private static final String SUBJECT_PREFIX = "github.";

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public String deriveSubject(JsonNode payload, Map<String, String> headers) {
        String event = headerCaseInsensitive(headers, HEADER_EVENT);
        String eventSegment = sanitize(event == null || event.isBlank() ? PLACEHOLDER : event);

        // The three events of an installation keep one order, also when the payload names its organization.
        if (isInstallationControl(payload, eventSegment)) {
            return SUBJECT_PREFIX + PLACEHOLDER + "." + PLACEHOLDER + "." + eventSegment;
        }

        String org = PLACEHOLDER;
        String repo = PLACEHOLDER;
        if (payload != null) {
            JsonNode repository = payload.path("repository");
            JsonNode organization = payload.path("organization");
            if (!repository.isMissingNode() && !repository.isNull()) {
                JsonNode owner = repository.path("owner");
                org = sanitize(orPlaceholder(owner.path("login").asString("")));
                repo = sanitize(orPlaceholder(repository.path("name").asString("")));
            } else if (!organization.isMissingNode() && !organization.isNull()) {
                org = sanitize(orPlaceholder(organization.path("login").asString("")));
            }
        }

        // Repository-lifecycle events (created/deleted/renamed/transferred/archived/…) are ORG-scoped.
        // The repo-name token is UNSTABLE across rename/transfer: the payload carries the NEW name, so a repo-tier
        // subject
        // built from it matches neither the monitored-repo filter `github.<owner>.<OLDrepo>.>` nor the
        // org filter, and the event (and every later event for that repo) is silently ACK-dropped while
        // the repo's data freezes. The workspace organization filter `github.<owner>.?.>`, keyed on the
        // stable owner, is the only tier that catches the rename in real time.
        // Residual: a transfer to a DIFFERENT owner derives the NEW owner and so reaches no filter of
        // the old workspace — that case heals on the next reconcile via RepositoryToMonitor.nativeId.
        if (GitHubEventType.REPOSITORY.getValue().equals(eventSegment)) {
            if (PLACEHOLDER.equals(org)) {
                // Owner is only absent on a malformed payload; fall back to the organization block so
                // the event still reaches the org tier rather than collapsing onto installation tier.
                JsonNode organization = payload == null ? null : payload.path("organization");
                if (organization != null && !organization.isMissingNode() && !organization.isNull()) {
                    org = sanitize(orPlaceholder(organization.path("login").asString("")));
                }
            }
            repo = PLACEHOLDER;
        }

        return SUBJECT_PREFIX + org + "." + repo + "." + eventSegment;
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

    @Override
    public String deriveDedupKey(byte[] body, Map<String, String> headers) {
        String deliveryId = headerCaseInsensitive(headers, HEADER_DELIVERY);
        if (deliveryId != null && !deliveryId.isBlank()) {
            return "github-" + deliveryId;
        }
        String event = headerCaseInsensitive(headers, HEADER_EVENT);
        return "github-" + sha256TruncatedHex(body, event);
    }

    @Override
    public Map<String, String> storedHeaders(JsonNode payload) {
        JsonNode installation = payload.path("installation").path("id");
        return positiveId(installation)
                ? Map.of(GitHubDeliveryRoute.INSTALLATION_ID, Long.toString(installation.asLong()))
                : Map.of();
    }

    private static String sanitize(String value) {
        if (value == null || value.isEmpty()) return PLACEHOLDER;
        return value.replace('.', '~');
    }

    private static String orPlaceholder(String value) {
        return value == null || value.isEmpty() ? PLACEHOLDER : value;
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
