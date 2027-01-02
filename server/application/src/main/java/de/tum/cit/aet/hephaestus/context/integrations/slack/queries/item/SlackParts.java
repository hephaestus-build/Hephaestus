package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread.SlackThreadParts.KIND;
import static de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread.SlackThreadParts.message;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion.Discussion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion.Message;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess.Selection;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadMessages;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.context.queries.ItemText;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackParts implements ItemParts<Scope> {
    /** More threads than a turn can use. Older ones stay one search away. */
    private static final int THREADS = 20;

    /** More answers than a turn hears. */
    private static final int OWN = 200;

    private static final Pattern MENTION = Pattern.compile("<@[A-Z0-9]{1,32}(?:\\|[^<>\\r\\n]*)?>");
    private static final Pattern PERMALINK = Pattern.compile("/archives/([CG][A-Z0-9]{1,31})/p([0-9]{10})([0-9]{6})");
    private static final Pattern URL = Pattern.compile("https://[^<>|\\s]+");
    private final SlackAccess selections;
    private final MessageTeams teams;
    private final ThreadProjection projection;
    private final ObjectMapper json;
    private final ChannelReaders readers;
    private final Clock clock;
    private final SlackFiles files;
    private final ItemText itemText;

    @EventListener
    public void changed(SlackThreadMessages.Changed change) {
        var row = change.selection();
        var item = new ItemRef(change.workspaceId(), row.item(), ThreadEvents.THREAD, change.connectionId());
        var current = view(change.workspaceId(), change.connectionId(), row);
        if (current.isEmpty()) {
            itemText.clear(item, PartType.COMMENT);
            return;
        }
        var thread = current.get();
        var urls = new ArrayList<URI>();
        var words = new LinkedHashMap<String, String>();
        for (var message : thread.discussion().messages()) {
            var url = message.url();
            if (url != null) urls.add(URI.create(url));
            words.put(message.ts(), visibleText(message.text()));
        }
        itemText.stored(item, PartType.COMMENT, thread.version(), urls, words);
    }

    @Override
    public Map<String, Kind> kinds() {
        return Map.of(
                KIND,
                new Kind(
                        "conversation",
                        "Read the opening message and replies in order. Attribute each decision to its author and link to that message.",
                        "Find threads by words in a message.",
                        Map.of(
                                PartType.COMMENT,
                                Declared.text("One message by its Slack timestamp. The first one opens the thread.")
                                        .written(),
                                PartType.ATTACHMENT,
                                new Declared(
                                        "One shared file by message timestamp and file ID.", Set.of(), true, true)),
                        Map.of("links", "Follow Slack links between threads. Links to other work are on each message."),
                        List.of("File contents")));
    }

    @Override
    public boolean shareWithMembers() {
        return true;
    }

    record View(MessageTeam team, Selection row, Discussion discussion, String version) {}

    private Optional<View> view(long workspace, long connection, Selection row) {
        var team = teams.findUse(workspace, connection)
                .allowed()
                .filter(active -> active.teamId().equals(row.team()))
                .orElse(null);
        if (team == null
                || projection.threadReadability(workspace, row.team(), row.channel(), row.root())
                        != ThreadProjection.ThreadReadability.READABLE) return Optional.empty();
        var payload = projection.threadPayload(workspace, row.team(), row.channel(), row.root());
        var turns = new ArrayList<Message>();
        // A stored thread holds a message that no model may read without its time. The thread is then not whole.
        boolean leftOut = false;
        for (var node : payload.path("messages")) {
            String stamp = node.path("ts").asString("");
            var at = SlackTs.toInstant(stamp);
            if (at == null) leftOut = true;
            if (at == null || at.isAfter(clock.instant())) continue;
            turns.add(new Message(
                    stamp,
                    at,
                    !row.root().equals(stamp),
                    node.path("edited").asBoolean(false),
                    node.path("author").asString(""),
                    node.path("text").asString(""),
                    null,
                    node.path("authorName").asString(null),
                    SlackLinks.message(team, row.channel(), row.root(), stamp)));
        }
        if (turns.isEmpty()) return Optional.empty();
        String revision = ThreadEvents.version(json.writeValueAsBytes(payload), row.latest())
                .value();
        return Optional.of(new View(
                team,
                row,
                new Discussion(
                        row.root(), turns, leftOut || payload.path("truncated").asBoolean(false)),
                revision));
    }

    public Optional<State> current(Principal principal, long item, String root) {
        // The version is that of the item, also when the message goes to another thread of its channel.
        return selections
                .addressed(principal, item, "", "")
                .flatMap(row -> view(principal.workspace(), principal.connection(), row))
                .flatMap(own -> (root.isEmpty() || root.equals(own.row().root())
                                ? Optional.of(own)
                                : selections
                                        .inChannel(principal, item, root)
                                        .flatMap(row -> view(principal.workspace(), principal.connection(), row)))
                        .map(to -> new State(
                                new ProviderVersion(own.version()),
                                selections
                                        .audience(
                                                principal.workspace(),
                                                principal.connection(),
                                                to.row(),
                                                principal.account())
                                        .version(),
                                to.discussion().messages().getLast().ts(),
                                "open")));
    }

    /** The people of a channel read all its threads. So the talk there is the channel, not one thread. */
    @Override
    public Optional<ItemParts.Messages> messages(ItemAccess<Scope> access, Address address) {
        var own = checked(access, address.item()).orElse(null);
        if (own == null) return Optional.empty();
        var views = new ArrayList<View>(List.of(own));
        var scope = access.parameters();
        for (var row : selections.channel(access, own.row().channel(), THREADS)) {
            if (row.item() == own.row().item()
                    || access.permitted()
                            .filter(ids -> !ids.contains(Long.toString(row.item())))
                            .isPresent()) continue;
            view(scope.workspaceId(), scope.connectionId(), row)
                    // Slack confirms an old thread before anybody reads it again. Nobody asked for this one.
                    .filter(v -> SlackTs.isAfter(v.row().root(), clock.instant().minus(SlackHistory.VISIBLE_HISTORY)))
                    .ifPresent(views::add);
        }
        var messages = new ArrayList<ItemParts.Posted>();
        var complete = new LinkedHashSet<String>();
        for (var view : views) {
            if (!view.discussion().partial())
                complete.add(Long.toString(view.row().item()));
            for (var message : view.discussion().messages())
                messages.add(new ItemParts.Posted(
                        Long.toString(view.row().item()),
                        view.row().root(),
                        message.ts(),
                        message.ts().equals(view.row().root()),
                        written(view, message).writer(),
                        written(view, message).name(),
                        message.sentAt(),
                        visibleText(message.text()),
                        false));
        }
        var bot = own.team().botUserId();
        // Without the ID of its bot, Hephaestus cannot write in Slack.
        if (bot == null) return Optional.of(new ItemParts.Messages(messages, complete));
        var self = new PersonIdentity(own.row().server(), bot, own.row().team());
        // An answer belongs to the thread of its question, also when it stands where everybody sees it.
        var items = views.stream().map(view -> view.row().item()).collect(Collectors.toSet());
        for (var answer : selections.own(scope.workspaceId(), scope.connectionId(), items, OWN)) {
            var at = SlackTs.toInstant(answer.ts());
            if (at != null)
                messages.add(new ItemParts.Posted(
                        Long.toString(answer.item()),
                        answer.root(),
                        answer.ts(),
                        answer.top(),
                        self,
                        null,
                        at,
                        visibleText(answer.text()),
                        false));
        }
        return Optional.of(new ItemParts.Messages(messages, complete));
    }

    private Optional<View> read(ItemAccess<Scope> access, String item) {
        var scope = access.parameters();
        return selections.list(access, Long.parseLong(item), 0, 1).stream()
                .findFirst()
                .flatMap(row -> view(scope.workspaceId(), scope.connectionId(), row));
    }

    private Optional<View> checked(ItemAccess<Scope> access, String item) {
        var before = read(access, item).orElse(null);
        if (before == null) return Optional.empty();
        if (SlackTs.isAfter(before.row().root(), clock.instant().minus(SlackHistory.VISIBLE_HISTORY)))
            return Optional.of(before);
        var confirmed = readers.confirm(before.team(), before.row().channel(), before.discussion());
        if (!before.discussion().messages().stream().allMatch(m -> confirmed.containsKey(m.ts())))
            return Optional.empty();
        return read(access, item).filter(before::equals);
    }

    @Override
    public Optional<Set<Long>> audience(ItemAccess<Scope> access, Address destination) {
        var scope = access.parameters();
        return read(access, destination.item())
                .filter(v -> destination.version().equals(Optional.of(v.version())))
                .flatMap(v -> selections
                        .audience(
                                scope.workspaceId(),
                                scope.connectionId(),
                                v.row(),
                                Objects.requireNonNull(v.team().botUserId()))
                        .accounts());
    }

    @Override
    public Optional<String> visibility(ItemAccess<Scope> access, Address address) {
        if (!KIND.equals(address.kind())) return Optional.empty();
        var view = read(access, address.item()).orElse(null);
        if (view == null) return Optional.empty();
        if (address.is(PartType.ATTACHMENT)) return files.visibility(view, address);
        if (address.partType().filter(type -> !type.equals(PartType.COMMENT)).isPresent()
                || address.version().filter(v -> !v.equals(view.version())).isPresent()
                || address.partKey()
                        .filter(m -> view.discussion().messages().stream().noneMatch(turn -> m.equals(turn.ts())))
                        .isPresent()) return Optional.empty();
        // The thread and the list of its messages are the same projection: the thread has no other words.
        return Optional.of(new CanonicalDigest()
                .add(view.version())
                .add(address.partKey().orElse(""))
                .hex());
    }

    /** The thread itself has no text of its own. Its fields say where it is and how long it is. */
    private static ItemContent thread(String item, View view) {
        var messages = view.discussion().messages();
        return new ItemContent(
                item,
                view.version(),
                Map.of("startedAt", messages.getFirst().sentAt().toString()),
                List.of(new ItemContent.Person(
                        ItemContent.Person.AUTHOR,
                        written(view, messages.getFirst()).writer(),
                        written(view, messages.getFirst()).name())),
                Map.of(PartType.COMMENT, messages.size()));
    }

    private static Part comment(View view, Message message) {
        String text = visibleText(message.text());
        var by = written(view, message);
        var part = new Part(PartType.COMMENT, message.ts(), view.version(), ItemContent.Format.TEXT, text)
                .fields(Map.of(PartList.THREAD, view.row().root()))
                .links(links(text))
                .by(by.writer(), by.name(), by.time());
        return message.reply()
                ? part.in(ItemContent.PartRef.of(PartType.COMMENT, view.row().root()))
                : part;
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        if (!KIND.equals(address.kind())) return Gap.UNSUPPORTED;
        var view = checked(access, address.item()).orElse(null);
        if (view == null) return Gap.REFUSED;
        if (address.is(PartType.ATTACHMENT)) return files.open(view, address);
        if (address.partType().filter(type -> !type.equals(PartType.COMMENT)).isPresent()
                || address.version().filter(v -> !v.equals(view.version())).isPresent()) return Gap.UNAVAILABLE;
        if (address.partType().isEmpty()) return new Content(thread(address.item(), view), Set.of(), Optional.empty());
        var parts = new ArrayList<Part>();
        for (var message : view.discussion().messages()) {
            if (address.partKey().filter(key -> !key.equals(message.ts())).isPresent()) continue;
            parts.add(comment(view, message));
        }
        if (parts.isEmpty()) return Gap.UNAVAILABLE;
        return new Content(
                new ItemContent(address.item(), view.version(), parts),
                Set.of(),
                view.discussion().partial() && address.partKey().isEmpty()
                        ? Optional.of(Gap.INCOMPLETE)
                        : Optional.empty());
    }

    @Override
    public ImageRead image(ItemAccess<Scope> access, Address address) {
        if (!address.is(PartType.ATTACHMENT)
                || address.version().isEmpty()
                || address.partKey().isEmpty()) return Gap.UNSUPPORTED;
        return checked(access, address.item())
                .<ImageRead>map(v -> files.image(v, address))
                .orElse(Gap.REFUSED);
    }

    static String visibleText(String text) {
        return MENTION.matcher(text).replaceAll("@someone");
    }

    static ItemContent.Written written(View view, Message message) {
        var writer = new PersonIdentity(
                view.row().server(), message.author(), view.row().team());
        String name = message.authorName();
        return new ItemContent.Written(
                writer,
                name == null || name.isBlank() || name.strip().equals(message.author()) ? null : visibleText(name),
                message.sentAt());
    }

    static List<URI> links(String text) {
        var links = new LinkedHashSet<URI>();
        var match = URL.matcher(text);
        while (match.find() && links.size() < 80) {
            try {
                URI uri = URI.create(match.group());
                String host = uri.getHost();
                if (host != null
                        && uri.getUserInfo() == null
                        && !host.equalsIgnoreCase("files.slack.com")
                        && !host.toLowerCase(Locale.ROOT).endsWith(".slack-files.com")) links.add(uri);
            } catch (IllegalArgumentException ignored) {
                // Slack text can contain a partial URL.
            }
        }
        return List.copyOf(links);
    }

    private static Address root(String item) {
        return Address.item(KIND, item);
    }

    public Optional<ItemContent> get(ItemAccess<Scope> access, String item) {
        return open(access, root(item)) instanceof Content content ? Optional.of(content.value()) : Optional.empty();
    }

    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return selections.list(access, 0, offset, limit).stream()
                .flatMap(row -> get(access, Long.toString(row.item())).stream())
                .toList();
    }

    public long count(ItemAccess<Scope> access) {
        return selections.count(access);
    }

    @Override
    public Candidates query(ItemAccess<Scope> access, Query query) {
        var page = query.page();
        var items = new LinkedHashSet<Address>();
        var passages = new HashMap<Address, List<Set<PersonIdentity>>>();
        Optional<String> complete = Optional.empty();
        if (query instanceof Find find) {
            if (!KIND.equals(find.kind())) return gap(Gap.UNSUPPORTED);
            return candidates(access, find.filter(), page);
        }
        var search = (Search) query;
        var root = search.root();
        // A thread has its messages to search. Its files are listed.
        var listed = root.partType().isEmpty() ? root.parts(PartType.COMMENT) : root;
        if (!(open(access, listed) instanceof Content content)) return gap(Gap.REFUSED);
        for (var part : content.value().parts()) {
            var address = root.part(part.partType(), part.partKey()).at(part.version());
            var match = search.text().isEmpty()
                    ? Optional.of(address)
                    : part.find(search.text()).map(address::at);
            if (match.isEmpty()) continue;
            items.add(match.get());
            passages.put(match.get(), List.of(content.authorsOf(part.ref())));
        }
        if (content.gap().isEmpty() && page.offset() == 0 && items.size() <= page.limit())
            complete = Optional.of(content.value().version());
        var next = items.size() > page.offset() + page.limit()
                ? Optional.of(new Page(page.offset() + page.limit(), page.limit()))
                : Optional.<Page>empty();
        return new Candidates(
                        items.stream().skip(page.offset()).limit(page.limit()).toList(),
                        complete.isPresent() ? Optional.empty() : Optional.of(Gap.INCOMPLETE),
                        next,
                        complete)
                .matching(passages);
    }

    /** Page over SQL matches. A live recheck can remove a candidate without moving the next page. */
    private Candidates candidates(ItemAccess<Scope> access, String filter, Page page) {
        var rows = selections.find(access, 0, filter, page.offset(), page.limit() + 1);
        var items = new ArrayList<Address>();
        for (var row : rows.stream().limit(page.limit()).toList()) {
            var item = Long.toString(row.item());
            var view = checked(access, item).orElse(null);
            if (view == null) continue;
            items.add(root(item).at(view.version()));
        }
        var next = rows.size() > page.limit() && page.offset() <= Integer.MAX_VALUE - 2 * page.limit()
                ? Optional.of(new Page(page.offset() + page.limit(), page.limit()))
                : Optional.<Page>empty();
        return new Candidates(items, Optional.of(Gap.INCOMPLETE), next, Optional.empty());
    }

    private static Candidates gap(Gap gap) {
        return Candidates.gap(gap);
    }

    public static Optional<ItemContent.Destination> destination(URI link) {
        var match = PERMALINK.matcher(link.getRawPath());
        if (!match.matches()) return Optional.empty();
        var stamp = match.group(2) + "." + match.group(3);
        return Optional.of(new ItemContent.Destination(
                match.group(1) + "/" + stamp,
                Optional.of(ItemContent.PartRef.of(PartType.COMMENT, stamp)),
                Optional.empty()));
    }

    public Optional<Address> parse(ItemAccess<Scope> access, URI link) {
        var scope = access.parameters();
        if (!"https".equals(link.getScheme())
                || link.getRawUserInfo() != null
                || link.getHost() == null
                || link.getPort() != -1) return Optional.empty();
        var match = PERMALINK.matcher(link.getRawPath());
        if (!match.matches()) return Optional.empty();
        var team = teams.findUse(scope.workspaceId(), scope.connectionId())
                .allowed()
                .orElse(null);
        if (team == null || !("https://" + link.getHost() + "/").equals(team.teamUrl())) return Optional.empty();
        String stamp = match.group(2) + "." + match.group(3);
        return selections
                .linkedItem(scope.workspaceId(), scope.connectionId(), match.group(1), stamp)
                .flatMap(id -> checked(access, Long.toString(id)))
                .filter(v -> v.discussion().messages().stream().anyMatch(m -> stamp.equals(m.ts())))
                .map(v -> message(Long.toString(v.row().item()), stamp, v.version()));
    }

    public URI link(ItemAccess<Scope> access, Address address) {
        var view = checked(access, address.item()).orElseThrow(SecurityException::new);
        if (visibility(access, address).isEmpty()) throw new SecurityException();
        // The key of a file starts with the timestamp of its message.
        var stamp = address.partKey().orElse(view.row().root()).split("/", 2)[0];
        return view.discussion().messages().stream()
                .filter(m -> stamp.equals(m.ts()))
                .map(Message::url)
                .filter(Objects::nonNull)
                .map(URI::create)
                .findFirst()
                .orElseThrow(SecurityException::new);
    }
}
