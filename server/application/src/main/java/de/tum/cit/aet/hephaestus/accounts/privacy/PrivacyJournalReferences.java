package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ResearchSubjectReference;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;

final class PrivacyJournalReferences {

    private static final Pattern NATIVE_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,255}");
    /** The form that {@code AiChoice.WORDING_VERSION} admits, so a manifest never names a version that no account can store. */
    private static final Pattern WORDING_VERSION = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    // The range of a default project end and the longest keep period, as TeamWorkRetentionService and its properties
    // accept them.
    private static final long EARLIEST_PROJECT_END_DAY =
            LocalDate.of(2000, 1, 1).toEpochDay();
    private static final long LATEST_PROJECT_END_DAY =
            LocalDate.of(2100, 12, 31).toEpochDay();
    private static final long LONGEST_KEEP_DAYS = 3660;
    private static final Set<String> LOG_TARGET_IDS = Set.of(
            "accountId",
            "beforeRevision",
            "bindingId",
            "browserSessionId",
            "connectionId",
            "consentId",
            "datasetId",
            "enrolmentId",
            "entryId",
            "experimentId",
            "grantId",
            "growthPointId",
            "itemId",
            "keepSessionId",
            "keepTokenId",
            "loginProviderId",
            "messageId",
            "monitorId",
            "recordId",
            "repositoryId",
            "scopeId",
            "sessionId",
            "shareId",
            "teamId",
            "tokenId",
            "transferId",
            "versionId",
            "workspaceId");

    private static final Set<String> TIMES = Set.of(
            "through",
            "windowFrom",
            "windowTo",
            "releasedAt",
            "useUntil",
            "decidedAt",
            "removedAt",
            "closedAt",
            "erasedAt",
            "eraseAfter",
            "copiesErasedThrough");
    private static final Set<String> LONGS = Set.of(
            "workspaceId",
            "beforeRevision",
            "accountId",
            "connectionId",
            "messageId",
            "repositoryId",
            "monitorId",
            "nativeId",
            "consentId",
            "loginProviderId",
            "endsOnDay",
            "keepUntilDay");
    private static final Set<String> BOOLEANS = Set.of(
            "externalCopiesRemoved",
            "externalCopiesUnconfirmed",
            "collected",
            "cleared",
            "providerResourceCleanupOwed");
    private static final Set<String> TEXTS = Set.of(
            "scope",
            "target",
            "receiptDigest",
            "reason",
            "closure",
            "change",
            "choice",
            "wording",
            "endScope",
            "policy",
            "collectionId",
            "channelId",
            "rowKey",
            "value",
            "slackTeamId",
            "slackUserId",
            "endedBy");

    private PrivacyJournalReferences() {}

    /**
     * Reads written references back into the types that {@link #validate} checks. A number with a fraction never
     * becomes an identifier: it would name another account, workspace or record.
     */
    static Map<String, Object> parse(JsonNode refs, ObjectReader strict) {
        if (!refs.isObject()) throw new IllegalArgumentException("Recovery references must be an object");
        Map<String, Object> typed = new HashMap<>();
        for (var field : refs.properties()) {
            typed.put(field.getKey(), parse(field.getKey(), field.getValue(), strict));
        }
        return typed;
    }

    private static Object parse(String name, JsonNode value, ObjectReader strict) {
        if (TIMES.contains(name)) return Instant.parse(text(value));
        if (TEXTS.contains(name)) return text(value);
        if (LONGS.contains(name)) return integral(value);
        if (BOOLEANS.contains(name)) {
            if (!value.isBoolean()) throw new IllegalArgumentException("Expected a boolean reference");
            return value.booleanValue();
        }
        return switch (name) {
            case "rowKeys", "replyDigests", "slackUserIds" ->
                elements(value).stream().map(PrivacyJournalReferences::text).toList();
            case "entryIds" ->
                elements(value).stream().map(id -> UUID.fromString(text(id))).toList();
            case "connectionIds" ->
                elements(value).stream().map(PrivacyJournalReferences::integral).toList();
            case "identities" ->
                elements(value).stream()
                        .map(identity -> strict.forType(PersonDataRecovery.NativeIdentity.class)
                                .<PersonDataRecovery.NativeIdentity>readValue(identity))
                        .toList();
            case "subjectLinks" ->
                elements(value).stream()
                        .map(link -> strict.forType(ResearchSubjectReference.class)
                                .<ResearchSubjectReference>readValue(link))
                        .toList();
            default -> value.isString() ? UUID.fromString(text(value)) : integral(value);
        };
    }

    private static String text(JsonNode value) {
        if (!value.isString()) throw new IllegalArgumentException("Expected a text reference");
        return value.stringValue();
    }

    private static long integral(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong())
            throw new IllegalArgumentException("Expected a whole-number reference");
        return value.longValue();
    }

    private static List<JsonNode> elements(JsonNode value) {
        if (!value.isArray()) throw new IllegalArgumentException("Expected a list reference");
        List<JsonNode> elements = new ArrayList<>();
        value.forEach(elements::add);
        return elements;
    }

    static void validate(PrivacyJournalKind kind, Map<String, Object> refs) {
        var required = kind.requiredReferences();
        var optional = optional(kind);
        if (!refs.keySet().containsAll(required)
                || (kind == PrivacyJournalKind.ENTRY_DELETED
                        && refs.containsKey("beforeRevision")
                        && !refs.containsKey("accountId"))
                || (kind == PrivacyJournalKind.RESEARCH_DATASET_RELEASED && !validResearchWindow(refs))
                || (kind == PrivacyJournalKind.SESSION_REVOKED && !validRevocation(refs))
                || (kind == PrivacyJournalKind.REPOSITORY_REMOVED && !validRepositoryRemoval(refs))
                || (kind == PrivacyJournalKind.TEAM_WORK_END_CHANGED && !validWorkEndChange(refs))
                || (kind == PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN
                        && refs.containsKey("slackUserIds") == refs.containsKey("slackUserId"))
                || refs.entrySet().stream()
                        .anyMatch(field -> (!required.contains(field.getKey()) && !optional.contains(field.getKey()))
                                || !valid(field.getKey(), field.getValue()))
                || (kind == PrivacyJournalKind.PERSON_ERASED
                        && Boolean.TRUE.equals(refs.get("externalCopiesRemoved"))
                        && refs.containsKey("externalCopiesUnconfirmed"))
                || ((kind == PrivacyJournalKind.PERSON_ERASED || kind == PrivacyJournalKind.SLACK_REPLIES_SETTLED)
                        && !refs.containsKey("accountId")
                        && refs.get("identities") instanceof List<?> identities
                        && identities.isEmpty())) {
            throw new IllegalArgumentException("Invalid recovery references for " + kind);
        }
    }

    /** An erasure date, a use deadline and the exclusive end of today's UTC period are not times when an event happened. */
    static boolean hasFutureEvent(PrivacyJournalKind kind, Map<String, Object> refs, Instant now) {
        for (var entry : refs.entrySet()) {
            if (entry.getValue() instanceof List<?> listed
                    && listed.stream()
                            .anyMatch(element -> element instanceof PersonDataRecovery.NativeIdentity identity
                                    && identity.linkedAt() != null
                                    && identity.linkedAt().isAfter(now))) return true;
            if (!(entry.getValue() instanceof Instant time) || !time.isAfter(now)) continue;
            if (kind == PrivacyJournalKind.CONNECTION_REMOVED && entry.getKey().equals("eraseAfter")) continue;
            if (kind == PrivacyJournalKind.RESEARCH_DATASET_RELEASED) {
                if (entry.getKey().equals("useUntil")) continue;
                if (entry.getKey().equals("windowTo")
                        && time.equals(now.truncatedTo(ChronoUnit.DAYS).plus(1, ChronoUnit.DAYS))) continue;
            }
            return true;
        }
        return false;
    }

    /** Only top-level internal identifiers and the revision to keep belong in the recovery log. */
    static Map<String, Object> logTargetIds(Map<String, Object> validated) {
        Map<String, Object> ids = new HashMap<>();
        validated.forEach((name, value) -> {
            if (LOG_TARGET_IDS.contains(name) && (value instanceof UUID || positiveLong(value))) {
                ids.put(name, value);
            }
        });
        return Map.copyOf(ids);
    }

    /**
     * Whether a fact about an account also names the person's identities. A backup can be older than the day on which
     * the person linked one, and it then holds that identity under another account or under none. The provider's next
     * member list ends a membership again by itself, so an end that it caused names none. A place in a team project
     * names none either: only an account that signed in can have one.
     */
    static boolean namesPerson(PrivacyJournalKind kind, Map<String, Object> refs) {
        return switch (kind) {
            case ACCOUNT_SUSPENDED, AI_CHOICE_NARROWED -> true;
            case MEMBERSHIP_ENDED -> !"PROVIDER".equals(refs.get("endedBy"));
            default -> false;
        };
    }

    private static Set<String> optional(PrivacyJournalKind kind) {
        return switch (kind) {
            case PERSON_ERASED -> Set.of("accountId", "externalCopiesUnconfirmed");
            case SLACK_REPLIES_SETTLED -> Set.of("accountId");
            // A withdrawal names the team member. An edit names the author and the first revision to keep.
            case ENTRY_DELETED -> Set.of("accountId", "beforeRevision");
            // An operator who writes the fact from the log events has no ids.
            case CONVERSATION_DELETED -> Set.of("entryIds");
            case SLACK_CHANNEL_ERASED -> Set.of("erasedAt", "copiesErasedThrough", "collected");
            case SESSION_REVOKED ->
                Set.of("keepTokenId", "keepSessionId", "sessionId", "browserSessionId", "tokenId", "grantId");
            // A fact that an earlier release recorded has no nativeId or no connectionId; recovery then stops only a
            // project that the restore names, on the server of its active connection.
            case REPOSITORY_REMOVED -> Set.of("monitorId", "repositoryId", "itemId", "nativeId", "connectionId");
            // A fact that an earlier release recorded has no endedBy; it replays as a departure only.
            case MEMBERSHIP_ENDED -> Set.of("endedBy", "identities");
            case ACCOUNT_SUSPENDED -> Set.of("identities");
            // A person who chose before Hephaestus recorded the wording has none.
            case AI_CHOICE_NARROWED -> Set.of("wording", "identities");
            // One decision withdraws the Slack users that it lists. A fact that an earlier release recorded names one.
            case SLACK_PARTICIPANT_WITHDRAWN -> Set.of("slackUserIds", "slackUserId");
            case RESEARCH_DATASET_RELEASED -> Set.of("windowFrom", "windowTo");
            case TEAM_WORK_END_CHANGED -> Set.of("teamId", "endsOnDay", "keepUntilDay");
            default -> Set.of();
        };
    }

    /** Earlier releases recorded neither bound. A partial or empty period cannot protect the days it names. */
    private static boolean validResearchWindow(Map<String, Object> refs) {
        if (!refs.containsKey("windowFrom") && !refs.containsKey("windowTo")) return true;
        return refs.get("windowFrom") instanceof Instant from
                && refs.get("windowTo") instanceof Instant to
                && from.isBefore(to)
                && from.equals(from.truncatedTo(ChronoUnit.DAYS))
                && to.equals(to.truncatedTo(ChronoUnit.DAYS));
    }

    private static boolean validRepositoryRemoval(Map<String, Object> refs) {
        // The native ID and the connection of a stopped project come with its item: a removal of kept work or of a
        // monitor has neither.
        if ((refs.containsKey("nativeId") || refs.containsKey("connectionId")) && !refs.containsKey("itemId"))
            return false;
        if (refs.containsKey("repositoryId")) return !refs.containsKey("monitorId");
        return refs.containsKey("monitorId") && !refs.containsKey("itemId");
    }

    /**
     * A set carries both days and a clear neither: a fact that lost its days must not read as a clear. The end lies in
     * the range that a change accepts. The keep-until follows it by at least a day and at most the longest keep period
     * (3660 days) plus a day. So two swapped days, which would end the work months early, refuse the fact.
     */
    private static boolean validWorkEndChange(Map<String, Object> refs) {
        // A team project's end names its team, and the workspace's end names none: nothing infers the scope.
        if ("TEAM_PROJECT".equals(refs.get("endScope")) != refs.containsKey("teamId")) return false;
        if (Boolean.TRUE.equals(refs.get("cleared")))
            return !refs.containsKey("endsOnDay") && !refs.containsKey("keepUntilDay");
        if (!(refs.get("endsOnDay") instanceof Number endsOn)
                || !(refs.get("keepUntilDay") instanceof Number keepUntil)) return false;
        long day = endsOn.longValue();
        long until = keepUntil.longValue();
        return day >= EARLIEST_PROJECT_END_DAY
                && day <= LATEST_PROJECT_END_DAY
                && until - day >= 1
                && until - day <= LONGEST_KEEP_DAYS + 1;
    }

    private static boolean validRevocation(Map<String, Object> refs) {
        if (!(refs.get("target") instanceof String target)) return false;
        return switch (target) {
            case "ACCOUNT" ->
                refs.size() == 3
                        || (refs.size() == 4 && (refs.containsKey("keepTokenId") || refs.containsKey("keepSessionId")));
            case "SESSION" -> refs.size() == 4 && refs.containsKey("sessionId");
            case "BROWSER_SESSION" -> refs.size() == 4 && refs.containsKey("browserSessionId");
            case "TOKEN" -> refs.size() == 4 && refs.containsKey("tokenId");
            case "MCP_GRANT" -> refs.size() == 4 && refs.containsKey("grantId");
            default -> false;
        };
    }

    private static boolean valid(String name, Object value) {
        return switch (name) {
            case "through",
                    "windowFrom",
                    "windowTo",
                    "releasedAt",
                    "useUntil",
                    "decidedAt",
                    "removedAt",
                    "closedAt",
                    "erasedAt",
                    "eraseAfter",
                    "copiesErasedThrough" -> value instanceof Instant;
            case "scope" -> "MONITORED_CHANNELS".equals(value);
            case "beforeRevision" -> value instanceof Long revision && revision > 0 && revision <= Integer.MAX_VALUE;
            case "target" -> value instanceof String;
            case "receiptDigest" ->
                value instanceof String digest && SHA256.matcher(digest).matches();
            // Empty when the delete only hid what was erased before it.
            case "entryIds" -> value instanceof List<?> ids && ids.stream().allMatch(UUID.class::isInstance);
            // Empty when only the workspace carried the login.
            case "connectionIds" ->
                value instanceof List<?> ids && ids.stream().allMatch(PrivacyJournalReferences::positiveLong);
            // A settled fact names at least one reply, by digest only.
            case "replyDigests" ->
                value instanceof List<?> digests
                        && !digests.isEmpty()
                        && digests.stream()
                                .allMatch(digest -> digest instanceof String text
                                        && SHA256.matcher(text).matches());
            case "rowKeys", "slackUserIds" ->
                value instanceof List<?> keys
                        && !keys.isEmpty()
                        && keys.stream()
                                .allMatch(key -> key instanceof String id
                                        && NATIVE_ID.matcher(id).matches());
            case "subjectLinks" ->
                value instanceof List<?> subjects
                        && subjects.stream().allMatch(ResearchSubjectReference.class::isInstance);
            case "reason" ->
                value instanceof String reason
                        && switch (reason) {
                            case "CONSENT_WITHDRAWN", "CONSENT_SUPERSEDED", "QUESTION_CHANGED", "ACCOUNT_ERASED" ->
                                true;
                            default -> false;
                        };
            case "closure" -> "DESTROYED".equals(value) || "ANONYMIZED".equals(value);
            case "change" -> "EDITED".equals(value) || "DELETED".equals(value);
            // Not CLOUD: it permits the most, so no choice narrows to it.
            case "choice" -> "NO_AI".equals(value) || "IN_HOUSE_ONLY".equals(value);
            case "wording" ->
                value instanceof String version
                        && WORDING_VERSION.matcher(version).matches();
            case "endedBy" -> "PERSON".equals(value) || "ADMIN".equals(value) || "PROVIDER".equals(value);
            // The workspace's end, or one team project's end inside it; validWorkEndChange ties the team to the scope.
            case "endScope" -> "WORKSPACE".equals(value) || "TEAM_PROJECT".equals(value);
            case "policy" -> "export".equals(value) || "inbound".equals(value);
            case "collectionId", "channelId", "rowKey", "value", "slackTeamId", "slackUserId" ->
                value instanceof String id && NATIVE_ID.matcher(id).matches();
            case "workspaceId",
                    "accountId",
                    "connectionId",
                    "messageId",
                    "repositoryId",
                    "monitorId",
                    "nativeId",
                    "consentId",
                    "loginProviderId",
                    "endsOnDay",
                    "keepUntilDay" -> positiveLong(value);
            case "entryId",
                    "keepTokenId",
                    "keepSessionId",
                    "sessionId",
                    "browserSessionId",
                    "tokenId",
                    "grantId",
                    "versionId",
                    "teamId" -> value instanceof UUID;
            case "externalCopiesRemoved", "collected", "cleared", "providerResourceCleanupOwed" ->
                value instanceof Boolean;
            // At least one listed copy is not confirmed gone; never written as a removal.
            case "externalCopiesUnconfirmed" -> Boolean.TRUE.equals(value);
            case "identities" ->
                value instanceof List<?> entries
                        && entries.stream().allMatch(PersonDataRecovery.NativeIdentity.class::isInstance);
            default -> value instanceof UUID || positiveLong(value);
        };
    }

    private static boolean positiveLong(Object value) {
        return (value instanceof Long id && id > 0) || (value instanceof Integer number && number > 0);
    }
}
