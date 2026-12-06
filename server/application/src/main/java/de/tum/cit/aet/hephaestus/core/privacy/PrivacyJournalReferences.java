package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ResearchSubjectReference;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> LOG_TARGET_IDS = Set.of(
            "accountId",
            "bindingId",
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
            "releasedAt",
            "useUntil",
            "decidedAt",
            "removedAt",
            "closedAt",
            "erasedAt",
            "copiesErasedThrough");
    private static final Set<String> LONGS =
            Set.of("workspaceId", "accountId", "connectionId", "messageId", "repositoryId", "monitorId", "consentId");
    /** The id lists of {@link PrivacyJournalKind#CONVERSATION_ENTRIES_DELETED}. */
    static final Set<String> CONVERSATION_ID_LISTS = Set.of(
            "entryIds",
            "residueIds",
            "conversationIds",
            "mentorMessageIds",
            "mentorPlaceIds",
            "mentorSourceIds",
            "mentorRequestIds");

    /** The legacy conversation's id lists, which name rows of {@code workspaceId}. */
    private static final Set<String> LEGACY_CONVERSATION_ID_LISTS = Set.of("entryIds", "residueIds", "conversationIds");

    private static final Set<String> CONVERSATION_DELETION_OPTIONAL = Set.of(
            "workspaceId",
            "entryIds",
            "residueIds",
            "conversationIds",
            "mentorMessageIds",
            "mentorPlaceIds",
            "mentorSourceIds",
            "mentorRequestIds");


    private static final Set<String> BOOLEANS =
            Set.of("externalCopiesRemoved", "externalCopiesUnconfirmed", "collected");
    private static final Set<String> TEXTS = Set.of(
            "scope",
            "target",
            "receiptDigest",
            "reason",
            "closure",
            "change",
            "policy",
            "collectionId",
            "channelId",
            "rowKey",
            "value",
            "slackTeamId",
            "slackUserId");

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
            case "rowKeys", "replyDigests" ->
                elements(value).stream().map(PrivacyJournalReferences::text).toList();
            case "entryIds",
                    "residueIds",
                    "conversationIds",
                    "mentorMessageIds",
                    "mentorPlaceIds",
                    "mentorSourceIds",
                    "mentorRequestIds" ->
                elements(value).stream()
                        .map(id -> UUID.fromString(text(id)))
                        .toList();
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
                || (kind == PrivacyJournalKind.SESSION_REVOKED && !validRevocation(refs))
                || (kind == PrivacyJournalKind.REPOSITORY_REMOVED && !validRepositoryRemoval(refs))
                || (kind == PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED && !validConversationDeletion(refs))
                || refs.entrySet().stream()
                        .anyMatch(field -> (!required.contains(field.getKey()) && !optional.contains(field.getKey()))
                                || !valid(kind, field.getKey(), field.getValue()))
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

    /** Only top-level internal identifiers belong in the recovery log. */
    static Map<String, Object> logTargetIds(Map<String, Object> validated) {
        Map<String, Object> ids = new HashMap<>();
        validated.forEach((name, value) -> {
            if (LOG_TARGET_IDS.contains(name) && (value instanceof UUID || positiveLong(value))) {
                ids.put(name, value);
            }
        });
        return Map.copyOf(ids);
    }

    private static Set<String> optional(PrivacyJournalKind kind) {
        return switch (kind) {
            case PERSON_ERASED -> Set.of("accountId", "externalCopiesUnconfirmed");
            case SLACK_REPLIES_SETTLED -> Set.of("accountId");
            case SLACK_CHANNEL_ERASED -> Set.of("erasedAt", "copiesErasedThrough", "collected");
            case SESSION_REVOKED -> Set.of("keepTokenId", "keepSessionId", "sessionId", "tokenId", "grantId");
            case REPOSITORY_REMOVED -> Set.of("monitorId", "repositoryId", "itemId");
            case CONVERSATION_ENTRIES_DELETED -> CONVERSATION_DELETION_OPTIONAL;
            default -> Set.of();
        };
    }

    /**
     * A fact names at least one id and at most {@link ConversationEntriesDeleted#MAX_IDS}. Legacy conversation rows belong to a
     * workspace, so their lists come with it; the person's own mentor rows have none.
     */
    private static boolean validConversationDeletion(Map<String, Object> refs) {
        int ids = 0;
        boolean legacy = false;
        for (String list : CONVERSATION_ID_LISTS) {
            if (refs.get(list) instanceof List<?> named) {
                ids += named.size();
                legacy |= LEGACY_CONVERSATION_ID_LISTS.contains(list) && !named.isEmpty();
            }
        }
        return ids > 0 && ids <= ConversationEntriesDeleted.MAX_IDS && (!legacy || refs.containsKey("workspaceId"));
    }

    private static boolean validRepositoryRemoval(Map<String, Object> refs) {
        if (refs.containsKey("repositoryId")) return !refs.containsKey("monitorId");
        return refs.containsKey("monitorId") && !refs.containsKey("itemId");
    }

    private static boolean validRevocation(Map<String, Object> refs) {
        if (!(refs.get("target") instanceof String target)) return false;
        return switch (target) {
            case "ACCOUNT" ->
                refs.size() == 3
                        || (refs.size() == 4 && (refs.containsKey("keepTokenId") || refs.containsKey("keepSessionId")));
            case "SESSION" -> refs.size() == 4 && refs.containsKey("sessionId");
            case "TOKEN" -> refs.size() == 4 && refs.containsKey("tokenId");
            case "MCP_GRANT" -> refs.size() == 4 && refs.containsKey("grantId");
            default -> false;
        };
    }

    private static boolean valid(PrivacyJournalKind kind, String name, Object value) {
        if (kind == PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED && name.equals("reason")) {
            return value instanceof String reason
                    && Arrays.stream(ConversationEntriesDeleted.Reason.values())
                            .anyMatch(known -> known.name().equals(reason));
        }
        if (CONVERSATION_ID_LISTS.contains(name)) {
            return value instanceof List<?> ids && ids.stream().allMatch(UUID.class::isInstance);
        }
        return switch (name) {
            case "through",
                    "releasedAt",
                    "useUntil",
                    "decidedAt",
                    "removedAt",
                    "closedAt",
                    "erasedAt",
                    "copiesErasedThrough" -> value instanceof Instant;
            case "scope" -> "MONITORED_CHANNELS".equals(value);
            case "target" -> value instanceof String;
            case "receiptDigest" ->
                value instanceof String digest && SHA256.matcher(digest).matches();
            // A settled fact names at least one reply, by digest only.
            case "replyDigests" ->
                value instanceof List<?> digests
                        && !digests.isEmpty()
                        && digests.stream()
                                .allMatch(digest -> digest instanceof String text
                                        && SHA256.matcher(text).matches());
            case "rowKeys" ->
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
            case "policy" -> "export".equals(value) || "inbound".equals(value);
            case "collectionId", "channelId", "rowKey", "value", "slackTeamId", "slackUserId" ->
                value instanceof String id && NATIVE_ID.matcher(id).matches();
            case "workspaceId", "accountId", "connectionId", "messageId", "repositoryId", "monitorId", "consentId" ->
                positiveLong(value);
            case "entryId", "keepTokenId", "keepSessionId", "sessionId", "tokenId", "grantId", "versionId", "teamId" ->
                value instanceof UUID;
            case "externalCopiesRemoved", "collected" -> value instanceof Boolean;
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
