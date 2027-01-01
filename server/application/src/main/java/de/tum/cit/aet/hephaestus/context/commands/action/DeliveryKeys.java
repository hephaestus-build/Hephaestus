package de.tum.cit.aet.hephaestus.context.commands.action;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.util.function.SingletonSupplier;

/**
 * The one home of the delivery key and marker formats (ADR 0151 decision 1). A key derives from source facts only,
 * never from an action, run, turn, entry or feedback row id, so it is stable across a restore that regenerates them.
 */
public final class DeliveryKeys {

    /** The Slack message metadata type of every post that Hephaestus writes into history. */
    public static final String SLACK_EVENT_TYPE = "hephaestus_delivery";

    private static final char SEPARATOR = '\u001f';
    private static final Pattern WORK_MARKER = Pattern.compile(
            "<!-- hephaestus:v1(?: lane=([0-9a-f]{40}) gen=([1-9][0-9]{0,9}))? key=([a-z]+:v1:[0-9a-f]{40})"
                    + " part=([a-z0-9-]{1,32}) -->");

    private DeliveryKeys() {}

    /** The kinds of a delivery key, its first segment. */
    public enum Kind {
        WORK,
        REPLY,
        RETRACT,
        SLACK,
        TASK,
        CHANNEL,
        NOTIFY,
        CARD,
        EMAIL,
        PUSH;

        String tag() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * {@code <kind>:v1:<hex>}: the lowercase hex of the first 20 bytes of SHA-256 over the workspace id and the inputs,
     * joined by U+001F, in the order that DELIVERY-KEY-INTERFACE § I-1 lists for the kind.
     */
    public static String key(Kind kind, long workspaceId, String... inputs) {
        return kind.tag() + ":v1:" + digest(workspaceId, inputs);
    }

    static String fromIdempotencyKey(String kind, @Nullable Long workspaceId, String idempotencyKey) {
        // Workspace IDs are positive. Zero names the outbox's instance scope.
        return kind + ":v1:" + scopedDigest(workspaceId == null ? 0 : workspaceId, idempotencyKey);
    }

    /** Whether the message carries this key. An action from before the delivery keys has one that only its row knows. */
    public static boolean isSentWithMessage(String deliveryKey) {
        return !deliveryKey.startsWith("v0:");
    }

    public static String problemSetDigest(Iterable<String> sortedProblemIds) {
        return HexFormat.of().formatHex(sha256(String.join(String.valueOf(SEPARATOR), sortedProblemIds)));
    }

    /** The copy lane of a copy on the work: workspace, provider target, account, {@code ON_WORK}, source obligation. */
    public static String copyLane(long workspaceId, String providerTarget, long accountId, String obligation) {
        return digest(workspaceId, providerTarget, Long.toString(accountId), "ON_WORK", obligation);
    }

    /** The marker that ends each native part of a copy on the work. */
    public static String workMarker(String lane, int gen, String key, String part) {
        return "<!-- hephaestus:v1 lane=" + lane + " gen=" + gen + " key=" + key + " part=" + part + " -->";
    }

    public static String reviewCommandKey(long workspaceId, String tool, String comment) {
        return "review-command:" + workspaceId + ":" + tool + ":" + comment;
    }

    /** Derive the possible keys once, and only if a comment actually ends with a reply marker. */
    public static Predicate<String> commandAnswers(long workspaceId, String tool, List<Long> commentIds) {
        var keys = SingletonSupplier.of(() -> commentIds.stream()
                .map(id -> fromIdempotencyKey(
                        Kind.REPLY.tag(), workspaceId, reviewCommandKey(workspaceId, tool, id.toString())))
                .collect(Collectors.toSet()));
        return body -> trailingWorkMarkers(body).stream()
                .anyMatch(marker -> marker.lane() == null
                        && marker.part().equals("reply")
                        && keys.obtain().contains(marker.key()));
    }

    /** The marker of a reply on the work, which has no lane and no generation. */
    public static String replyMarker(String key) {
        return "<!-- hephaestus:v1 key=" + key + " part=reply -->";
    }

    /** The part that the marker of a declared action names. */
    public static final String ACTION_PART = "action";

    /** The marker of a text that a declared action writes on the work. It has no lane and no generation. */
    public static String actionMarker(String key) {
        return actionMarker(key, ACTION_PART);
    }

    /** The marker of one of several texts that a declared action writes. */
    public static String actionMarker(String key, String part) {
        return "<!-- hephaestus:v1 key=" + key + " part=" + part + " -->";
    }

    /** Whether a declared action has the key. */
    public static boolean isActionKey(String key) {
        return key.startsWith("act:");
    }

    /** A parsed GitHub or GitLab marker; {@code lane} and {@code gen} are absent on a reply. */
    public record WorkMarker(
            @Nullable String lane, @Nullable Integer gen, String key, String part) {}

    /** The markers in a comment or note body, in order. */
    public static List<WorkMarker> parseWorkMarkers(String body) {
        return WORK_MARKER
                .matcher(body)
                .results()
                .map(m -> new WorkMarker(
                        m.group(1), m.group(2) == null ? null : Integer.valueOf(m.group(2)), m.group(3), m.group(4)))
                .toList();
    }

    /** The one marker of a body, if it has exactly one. */
    public static Optional<WorkMarker> workMarkerOf(String body) {
        var markers = parseWorkMarkers(body);
        return markers.size() == 1 ? Optional.of(markers.getFirst()) : Optional.empty();
    }

    /** Reads only standalone markers among the final comment lines of a native part. */
    public static List<WorkMarker> trailingWorkMarkers(String body) {
        var lines = body.stripTrailing().lines().toList();
        int first = lines.size();
        while (first > 0) {
            String line = lines.get(first - 1).strip();
            if (!line.isEmpty() && !(line.startsWith("<!--") && line.endsWith("-->"))) break;
            first--;
        }
        var markers = new ArrayList<WorkMarker>();
        for (String line : lines.subList(first, lines.size())) {
            var marker = WORK_MARKER.matcher(line.strip());
            if (!marker.matches()) continue;
            try {
                Integer gen = marker.group(2) == null ? null : Integer.valueOf(marker.group(2));
                markers.add(new WorkMarker(marker.group(1), gen, marker.group(3), marker.group(4)));
            } catch (NumberFormatException overflow) {
                // A provider can return an arbitrary comment. A generation outside the storage range proves nothing.
            }
        }
        return List.copyOf(markers);
    }

    /** The {@code kind} values of the Slack metadata payload. */
    public enum SlackKind {
        ANSWER(true),
        MESSAGE(true),
        TASK(false),
        CHANNEL(true),
        NOTIFY(false),
        CARD(false),
        RECEIPT(false),
        CONTINUATION(false),
        /** A failure line answers nothing, so after a restore the question is answered again. */
        FAILURE(false);

        private final boolean covers;

        SlackKind(boolean covers) {
            this.covers = covers;
        }

        /** Whether a post of this kind proves that its covered messages were answered. */
        public boolean covers() {
            return covers;
        }

        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * The Slack metadata payload: {@code {"v": 1, "kind", "key", "covers", "gen"}}. {@code covers} is empty unless the
     * kind covers; {@code gen} is set only for a card.
     */
    public record SlackPayload(
            SlackKind kind,
            String key,
            List<String> covers,
            @Nullable Integer gen) {
        public SlackPayload {
            covers = List.copyOf(covers);
            if (!kind.covers() && !covers.isEmpty())
                throw new IllegalArgumentException("A " + kind.value() + " post covers no messages");
            if (covers.size() > 10) throw new IllegalArgumentException("A post covers at most 10 messages");
            if ((gen != null) != (kind == SlackKind.CARD))
                throw new IllegalArgumentException("Only a card post carries an update generation");
        }

        /** The metadata {@code event_payload}: {@code v}, {@code kind}, {@code key}, and {@code covers} and {@code gen} only where set. */
        public Map<String, Object> toMetadata() {
            var payload = new LinkedHashMap<String, Object>();
            payload.put("v", 1);
            payload.put("kind", kind.value());
            payload.put("key", key);
            if (!covers.isEmpty()) payload.put("covers", covers);
            if (gen != null) payload.put("gen", gen);
            return payload;
        }

        /**
         * Reads an {@code event_payload} of type {@link #SLACK_EVENT_TYPE}. Empty for any other shape, so a reader never
         * guesses at a payload that it cannot prove.
         */
        public static Optional<SlackPayload> fromMetadata(@Nullable Map<String, ?> payload) {
            if (payload == null || !(payload.get("v") instanceof Number v) || v.intValue() != 1)
                return Optional.empty();
            if (!(payload.get("kind") instanceof String kindValue) || !(payload.get("key") instanceof String key))
                return Optional.empty();
            SlackKind kind;
            try {
                kind = SlackKind.valueOf(kindValue.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
            var covers = new ArrayList<String>();
            if (payload.get("covers") instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof String ts)) return Optional.empty();
                    covers.add(ts);
                }
            } else if (payload.containsKey("covers")) return Optional.empty();
            Integer gen = null;
            if (payload.get("gen") instanceof Number number) gen = number.intValue();
            else if (payload.containsKey("gen")) return Optional.empty();
            try {
                return Optional.of(new SlackPayload(kind, key, covers, gen));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
    }

    private static String digest(long workspaceId, String... inputs) {
        if (workspaceId <= 0) throw new IllegalArgumentException("A delivery key needs a workspace");
        return scopedDigest(workspaceId, inputs);
    }

    private static String scopedDigest(long workspaceId, String... inputs) {
        var joined = new StringBuilder(Long.toString(workspaceId));
        for (String input : inputs) {
            if (input.indexOf(SEPARATOR) >= 0) throw new IllegalArgumentException("An input holds the separator");
            joined.append(SEPARATOR).append(input);
        }
        return HexFormat.of().formatHex(Arrays.copyOf(sha256(joined.toString()), 20));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }
}
