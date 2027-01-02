package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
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
    private static final Set<String> LOG_TARGET_IDS = Set.of(
            "organizationId",
            "accountId",
            "bindingId",
            "connectionId",
            "consentId",
            "enrolmentId",
            "experimentId",
            "growthPointId",
            "itemId",
            "loginProviderId",
            "messageId",
            "monitorId",
            "recordId",
            "repositoryId",
            "scopeId",
            "shareId",
            "transferId",
            "workspaceId");

    private static final Set<String> TIMES =
            Set.of("through", "decidedAt", "erasedAt", "eraseAfter", "postedAt", "copiesErasedThrough");
    private static final Set<String> LONGS = Set.of(
            "workspaceId",
            "organizationId",
            "accountId",
            "connectionId",
            "messageId",
            "repositoryId",
            "monitorId",
            "nativeId",
            "consentId",
            "loginProviderId");
    private static final Set<String> BOOLEANS = Set.of(
            "enabled",
            "externalCopiesRemoved",
            "externalCopiesUnconfirmed",
            "collected",
            "providerResourceCleanupOwed");
    private static final Set<String> TEXTS = Set.of(
            "scope",
            "change",
            "choice",
            "wording",
            "policy",
            "collectionId",
            "channelId",
            "conversation",
            "message",
            "value",
            "slackTeamId",
            "endedBy");

    private static final Set<String> SLACK_PLACE = Set.of("slackTeamId", "channelId", "message");
    private static final Set<String> SLACK_LOOKS = Set.of("itemId", "postedAt", "copiesErasedThrough");

    private static final Set<String> STOPPED_PROJECT = Set.of("repositoryId", "itemId", "nativeId", "connectionId");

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
            case "copyDigests", "slackUserIds" ->
                elements(value).stream().map(PrivacyJournalReferences::text).toList();
            case "joinedIds" ->
                elements(value).stream().map(id -> UUID.fromString(text(id))).toList();
            case "identities" ->
                elements(value).stream()
                        .map(identity -> strict.forType(PersonDataRecovery.NativeIdentity.class)
                                .<PersonDataRecovery.NativeIdentity>readValue(identity))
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
                || (kind == PrivacyJournalKind.REPOSITORY_REMOVED && !validRepositoryRemoval(refs))
                || (kind == PrivacyJournalKind.SLACK_MESSAGE_CHANGED && !validSlackMessage(refs))
                || refs.entrySet().stream()
                        .anyMatch(field -> (!required.contains(field.getKey()) && !optional.contains(field.getKey()))
                                || !valid(field.getKey(), field.getValue()))
                || (kind == PrivacyJournalKind.PERSON_ERASED
                        && (Boolean.TRUE.equals(refs.get("externalCopiesRemoved"))
                                ? refs.containsKey("externalCopiesUnconfirmed")
                                : refs.containsKey("copyDigests") && !refs.containsKey("externalCopiesUnconfirmed")))
                || (kind == PrivacyJournalKind.PERSON_ERASED
                        && !refs.containsKey("accountId")
                        && refs.get("identities") instanceof List<?> identities
                        && identities.isEmpty())) {
            throw new IllegalArgumentException("Invalid recovery references for " + kind);
        }
    }

    /**
     * An erasure date, a use deadline, the exclusive end of today's UTC period and the end of the tool calls that an
     * erasure covers are not times when an event happened.
     */
    static boolean hasFutureEvent(PrivacyJournalKind kind, Map<String, Object> refs, Instant now) {
        for (var entry : refs.entrySet()) {
            if (entry.getValue() instanceof List<?> listed
                    && listed.stream()
                            .anyMatch(element -> element instanceof PersonDataRecovery.NativeIdentity identity
                                    && identity.linkedAt() != null
                                    && identity.linkedAt().isAfter(now))) return true;
            if (!(entry.getValue() instanceof Instant time) || !time.isAfter(now)) continue;
            if (kind == PrivacyJournalKind.CONNECTION_REMOVED && entry.getKey().equals("eraseAfter")) continue;
            if ((kind == PrivacyJournalKind.SLACK_CHANNEL_ERASED || kind == PrivacyJournalKind.SLACK_MESSAGE_CHANGED)
                    && entry.getKey().equals("copiesErasedThrough")) continue;
            return true;
        }
        return false;
    }

    /**
     * Only top-level internal identifiers belong in the recovery log, and {@code endedBy} with one of its fixed values:
     * recovery refuses an ended membership without it, and a restore can have only the log.
     */
    static Map<String, Object> logTargetIds(Map<String, Object> validated) {
        Map<String, Object> ids = new HashMap<>();
        validated.forEach((name, value) -> {
            // One deletion names every record that it took, so the log event alone can repeat it.
            if (name.equals("joinedIds")
                    || (name.equals("endedBy") && valid(name, value))
                    || (LOG_TARGET_IDS.contains(name) && (value instanceof UUID || positiveLong(value)))) {
                ids.put(name, value);
            }
        });
        return Map.copyOf(ids);
    }

    /**
     * Whether a fact about an account also names the person's identities. A backup can be older than the day on which
     * the person linked one, and it then holds that identity under another account or under none. The provider's next
     * member list ends a membership again by itself, so an end that it caused names none.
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
            case PERSON_ERASED -> Set.of("accountId", "externalCopiesUnconfirmed", "copyDigests");
            case CONVERSATION_DELETED -> Set.of("message");
            // The records that the deleted one took in when two accounts of the person became one.
            case RECORD_DELETED -> Set.of("joinedIds");
            case SLACK_CHANNEL_ERASED -> Set.of("erasedAt", "copiesErasedThrough", "collected");
            case SLACK_MESSAGE_CHANGED ->
                Set.of(
                        "messageId",
                        "itemId",
                        "postedAt",
                        "copiesErasedThrough",
                        "slackTeamId",
                        "channelId",
                        "message",
                        "through");
            // The log event of a stopped project has no nativeId: recovery then needs the restored repository.
            case REPOSITORY_REMOVED -> Set.of("monitorId", "repositoryId", "itemId", "nativeId", "connectionId");
            case MEMBERSHIP_ENDED -> Set.of("identities");
            case ACCOUNT_SUSPENDED -> Set.of("identities");
            // The log event has neither, so a fact that an operator writes from it has none.
            case AI_CHOICE_NARROWED -> Set.of("wording", "identities");
            default -> Set.of();
        };
    }

    /**
     * Every message has its place in Slack. A stored one has an ID too, and one that only a session holds has the time
     * of the change instead. A deleted one that sessions could read in its thread also names the item of the thread and
     * the time of the looks.
     */
    private static boolean validSlackMessage(Map<String, Object> refs) {
        if (SLACK_LOOKS.stream().anyMatch(refs::containsKey)
                && !(refs.containsKey("messageId")
                        && refs.keySet().containsAll(SLACK_LOOKS)
                        && "DELETED".equals(refs.get("change")))) return false;
        return refs.keySet().containsAll(SLACK_PLACE) && refs.containsKey("messageId") != refs.containsKey("through");
    }

    private static boolean validRepositoryRemoval(Map<String, Object> refs) {
        if (refs.containsKey("monitorId")) return STOPPED_PROJECT.stream().noneMatch(refs::containsKey);
        return refs.keySet().containsAll(Set.of("repositoryId", "itemId", "connectionId"));
    }

    private static boolean valid(String name, Object value) {
        return switch (name) {
            case "through", "decidedAt", "erasedAt", "eraseAfter", "postedAt", "copiesErasedThrough" ->
                value instanceof Instant;
            case "scope" -> "MONITORED_CHANNELS".equals(value);
            // Empty when the delete only hid what was erased before it.
            case "joinedIds" ->
                value instanceof List<?> ids && !ids.isEmpty() && ids.stream().allMatch(UUID.class::isInstance);
            // A proof names the copies by digest only.
            case "copyDigests" ->
                value instanceof List<?> digests
                        && !digests.isEmpty()
                        && digests.stream().distinct().count() == digests.size()
                        && digests.stream()
                                .allMatch(digest -> digest instanceof String text
                                        && SHA256.matcher(text).matches());
            case "slackUserIds" ->
                value instanceof List<?> keys
                        && !keys.isEmpty()
                        && keys.stream()
                                .allMatch(key -> key instanceof String id
                                        && NATIVE_ID.matcher(id).matches());
            case "change" -> "EDITED".equals(value) || "DELETED".equals(value);
            // Not CLOUD: it permits the most, so no choice narrows to it.
            case "choice" -> "NO_AI".equals(value) || "IN_HOUSE_ONLY".equals(value);
            case "wording" ->
                value instanceof String version
                        && WORDING_VERSION.matcher(version).matches();
            case "endedBy" -> "PERSON".equals(value) || "ADMIN".equals(value) || "PROVIDER".equals(value);
            case "policy" -> "export".equals(value) || "inbound".equals(value);
            case "collectionId", "channelId", "conversation", "message", "value", "slackTeamId" ->
                value instanceof String id && NATIVE_ID.matcher(id).matches();
            case "workspaceId",
                    "accountId",
                    "connectionId",
                    "messageId",
                    "repositoryId",
                    "monitorId",
                    "nativeId",
                    "consentId",
                    "loginProviderId" -> positiveLong(value);
            case "enabled", "externalCopiesRemoved", "collected", "providerResourceCleanupOwed" ->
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
