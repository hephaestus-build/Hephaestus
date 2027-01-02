package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DirectReplies;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread.SlackThreadParts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Only the receiving installation knows which mention is an address to Hephaestus. */
@RequiredArgsConstructor
public final class SlackMessageEvents implements Integration.Listen<SlackMessageEvents.Delivery>, DirectReplies {
    private final MessageTeams teams;
    private final AccountIdentityQuery identities;
    private final AccountMembershipQuery members;
    private final LinkHosts hosts;

    @Override
    public Set<Change<?, ?>> writes() {
        return Set.of(SlackRequests.POST, SlackRequests.EDIT, SlackRequests.DELETE);
    }

    @Override
    public boolean linked(Principal owner, Place place) {
        if (!"slack".equals(owner.integration())
                || !place.channel().matches("D[A-Z0-9]{1,31}")
                || !validTimestamp(place.message())
                || owner.workspace() != place.receiver().workspaceId()
                || owner.connection() != place.receiver().connectionId()
                || owner.account().equals(place.sender())) return false;
        var team =
                teams.findUse(owner.workspace(), owner.connection()).allowed().orElse(null);
        return team != null
                && owner.team().equals(team.teamId())
                && owner.account().equals(team.botUserId())
                && (team.since() == null || !EarlierConnection.owns(place.message(), team.since()))
                && members.isActiveMember(owner.workspace(), place.account())
                && identities
                        .resolveActiveAccountId(owner.server(), place.sender(), owner.team())
                        .filter(account -> account == place.account())
                        .isPresent();
    }

    @Override
    public Optional<String> send(ActionClient client, DirectReplies.Delivery delivery) {
        var address = new SlackRequests.Direct(
                delivery.place().channel(), delivery.place().thread().orElse(null));
        if (!validTimestamp(delivery.place().message())
                || delivery.place()
                        .thread()
                        .filter(root -> root.compareTo(delivery.place().message()) > 0)
                        .isPresent()
                || delivery.nativeId()
                        .filter(id -> !validTimestamp(id)
                                || id.compareTo(delivery.place().message()) <= 0)
                        .isPresent()) throw new IllegalArgumentException("Invalid Slack answer address");
        var operation = delivery.nativeId().isEmpty()
                ? SlackRequests.POST
                : delivery.text().isPresent() ? SlackRequests.EDIT : SlackRequests.DELETE;
        var marker = new CanonicalDigest().add(delivery.key()).hex();
        var result = client.sendAtTransport(
                operation,
                guard -> delivery.text().isEmpty()
                        ? new SlackRequests.Write(address, delivery.nativeId().orElseThrow(), "", marker, guard)
                        : SlackConversationPosts.reply(
                                address,
                                delivery.nativeId().orElse(""),
                                delivery.text().orElseThrow(),
                                marker,
                                hosts.of(client.principal().workspace()),
                                guard));
        if (!result.accepted()) return Optional.empty();
        if (!validTimestamp(result.stamp())) throw new IllegalStateException("Slack did not identify its reply");
        return Optional.of(result.stamp());
    }

    public static final Pattern ID = Pattern.compile("[A-Za-z0-9]{1,64}");
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{10}\\.[0-9]{6}");

    public static @Nullable String text(JsonNode object, String field) {
        var value = object.path(field);
        return value.isString() ? value.asString() : null;
    }

    /** Quoting a mention or discussing the app with another person must not prompt a public reply. */
    static boolean isMention(JsonNode message, String bot) {
        return message.path("text").asString("").stripLeading().startsWith("<@" + bot + ">");
    }

    public static boolean validTimestamp(String ts) {
        return TIMESTAMP.matcher(ts).matches();
    }

    public static boolean validMessage(JsonNode event) {
        var source = SlackChannelEvents.message(event);
        String ts = text(source, "ts");
        String root = text(source, "thread_ts");
        String edit = text(source.path("edited"), "ts");
        return ts != null
                && validTimestamp(ts)
                && (!source.has("thread_ts") || (root != null && validTimestamp(root) && root.compareTo(ts) <= 0))
                && (!SlackChannelEvents.isEdit(event)
                        || (edit != null && validTimestamp(edit) && edit.compareTo(ts) >= 0));
    }

    public sealed interface Delivery {
        JsonNode event();
    }

    record Channel(JsonNode event, String bot, long item, String version) implements Delivery {
        @Override
        public String toString() {
            return "Slack channel event for item " + item;
        }

        Channel {
            if (item <= 0 || version.isBlank() || bot.isBlank()) throw new IllegalArgumentException();
        }
    }

    public record Direct(JsonNode event, String bot) implements Delivery {
        @Override
        public String toString() {
            return "Slack direct message";
        }

        public Direct {
            if (bot.isBlank()) throw new IllegalArgumentException();
        }
    }

    @Override
    public Observation.DirectInput direct(Delivery verified, Observation message) {
        if (!(verified instanceof Direct direct) || !translate(direct).contains(message))
            throw new IllegalArgumentException("The delivery does not contain this direct message");
        if (message.kind() == Kind.MESSAGE_REMOVED) return new Observation.DirectInput("", false);
        var source = SlackChannelEvents.message(direct.event());
        return new Observation.DirectInput(source.path("text").asString(""), hasFile(source));
    }

    public static boolean hasFile(JsonNode source) {
        return "file_share".equals(source.path("subtype").asString(""))
                || source.path("has_files").asBoolean(false)
                || !source.path("files").isEmpty();
    }

    @Override
    public Set<Kind> reports() {
        return Set.of(Kind.MESSAGE_ADDED, Kind.MESSAGE_EDITED, Kind.MESSAGE_REMOVED);
    }

    @Override
    public List<Observation> translate(Delivery delivery) {
        return observations(delivery);
    }

    public static List<Observation> observations(Delivery delivery) {
        JsonNode event = delivery.event();
        if (!"message".equals(event.path("type").asString(""))) return List.of();
        String subtype = event.path("subtype").asString("");
        var kind = switch (subtype) {
            case "message_deleted" -> Kind.MESSAGE_REMOVED;
            case "message_changed" -> Kind.MESSAGE_EDITED;
            case "", "thread_broadcast", "file_share", "me_message" -> Kind.MESSAGE_ADDED;
            default -> null;
        };
        if (kind == null) return List.of();
        boolean deletion = kind == Kind.MESSAGE_REMOVED;
        var source = deletion ? event.path("previous_message") : SlackChannelEvents.message(event);
        String user = Optional.ofNullable(text(source, "user")).orElse("");
        String ts = deletion
                ? event.path("deleted_ts").asString("")
                : source.path("ts").asString("");
        String root = source.path("thread_ts").asString(ts);
        if (deletion
                && ((source.has("ts") && !ts.equals(text(source, "ts")))
                        || (source.has("channel") && !event.path("channel").equals(source.path("channel")))))
            return List.of();
        if (!validTimestamp(ts)
                || !validTimestamp(root)
                || root.compareTo(ts) > 0
                || (!deletion && !validMessage(event))) return List.of();
        if (source.has("bot_id")
                || (!deletion && user.isBlank())
                || (!user.isEmpty() && !ID.matcher(user).matches())) return List.of();
        String channel = event.path("channel").asString("");
        if (!ID.matcher(channel).matches()) return List.of();
        @Nullable String item;
        Optional<String> version;
        String thread;
        Address address;
        switch (delivery) {
            case Direct direct -> {
                if (SlackChannelEvents.isChannelMessage(event)
                        || "me_message".equals(subtype)
                        || !channel.startsWith("D")
                        || user.isBlank()
                        || direct.bot().equals(user)) return List.of();
                item = null;
                version = Optional.of(
                        kind == Kind.MESSAGE_EDITED
                                ? source.path("edited").path("ts").asString("")
                                : ts);
                thread = channel;
                address = Address.DIRECT;
            }
            case Channel selected -> {
                if (!SlackChannelEvents.isChannelMessage(event)
                        || !(channel.startsWith("C") || channel.startsWith("G"))
                        || selected.bot().equals(user)) return List.of();
                item = Long.toString(selected.item());
                version = Optional.of(selected.version());
                thread = root;
                address = !deletion && isMention(source, selected.bot()) ? Address.MENTION : Address.SHARED;
            }
        }
        String occurrence = switch (kind) {
            case MESSAGE_EDITED -> source.path("edited").path("ts").asString("");
            case MESSAGE_REMOVED -> event.path("event_ts").asString("");
            default -> ts;
        };
        return List.of(new Observation(
                kind,
                item,
                deletion ? "deleted" : "posted",
                version.map(ProviderVersion::new),
                Optional.of(thread),
                Optional.of(new MessageId(ts)),
                root.equals(ts) ? Optional.empty() : Optional.of(new MessageId(root)),
                user.isBlank() ? Actor.UNKNOWN : Actor.PERSON,
                Optional.of(user).filter(value -> !value.isBlank()),
                Optional.ofNullable(SlackTs.toInstant(occurrence)),
                address,
                item == null || deletion
                        ? Optional.empty()
                        : Optional.of(SlackThreadParts.message(item, ts, version.orElseThrow()))));
    }
}
