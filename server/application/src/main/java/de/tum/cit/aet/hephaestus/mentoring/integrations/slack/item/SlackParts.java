package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion.Discussion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion.Message;
import de.tum.cit.aet.hephaestus.context.queries.ItemText;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackAccess.Scope;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackAccess.Selection;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadMessages;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackHistory;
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
    private static final String KIND = ThreadEvents.THREAD.value();
    private static final String MESSAGES = "messages";
    private static final String FILES = "files";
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
            itemText.clear(item, MESSAGES);
            return;
        }
        var thread = current.get();
        var urls = new ArrayList<URI>();
        var places = new LinkedHashMap<String, String>();
        for (var message : thread.discussion().messages()) {
            var url = message.url();
            if (url != null) urls.add(URI.create(url));
            places.put(message.ts(), visibleText(message.text()));
        }
        itemText.stored(item, MESSAGES, thread.version(), urls, places);
    }

    public static Address message(String item, String stamp, String revision) {
        return new Address(KIND, item, MESSAGES, Optional.of(stamp), Optional.of(revision));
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
                                MESSAGES,
                                "Read the messages or one message by its Slack timestamp.",
                                FILES,
                                "Read a shared file by message timestamp and file ID."),
                        Map.of("links", "Follow Slack links between threads. Links to other work are on each message."),
                        Set.of(FILES),
                        Set.of(MESSAGES, FILES),
                        Set.of(),
                        List.of("File contents")));
    }

    @Override
    public Optional<String> sharedPart(String kind) {
        return KIND.equals(kind) ? Optional.of(MESSAGES) : Optional.empty();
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
        for (var node : payload.path("messages")) {
            String stamp = node.path("ts").asString("");
            var at = SlackTs.toInstant(stamp);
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
                new Discussion(row.root(), turns, payload.path("truncated").asBoolean(false)),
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

    @Override
    public Optional<String> discussionPart(String kind) {
        return sharedPart(kind);
    }

    /** The people of a channel read all its threads. So the talk there is the channel, not one thread. */
    @Override
    public Optional<ItemParts.Messages> discussion(ItemAccess<Scope> access, Address address) {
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
                        byline(view, message).writer(),
                        byline(view, message).name(),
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
        if (FILES.equals(address.part())) return files.visibility(view, address);
        if (!MESSAGES.equals(address.part())
                || address.version().filter(v -> !v.equals(view.version())).isPresent()
                || address.member()
                        .filter(m -> view.discussion().messages().stream().noneMatch(turn -> m.equals(turn.ts())))
                        .isPresent()) return Optional.empty();
        return Optional.of(new CanonicalDigest()
                .add(view.version())
                .add(address.member().orElse(""))
                .hex());
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        if (!KIND.equals(address.kind())) return Gap.UNSUPPORTED;
        var view = checked(access, address.item()).orElse(null);
        if (view == null) return Gap.REFUSED;
        if (FILES.equals(address.part())) return files.open(view, address);
        if (!MESSAGES.equals(address.part())
                || address.version().filter(v -> !v.equals(view.version())).isPresent()) return Gap.UNAVAILABLE;
        var parts = new ArrayList<Part>();
        for (var message : view.discussion().messages()) {
            if (address.member().filter(member -> !member.equals(message.ts())).isPresent()) continue;
            String text = visibleText(message.text());
            parts.add(new Part(message.ts(), ItemContent.Kind.TEXT, text, links(text), byline(view, message)));
        }
        if (parts.isEmpty()) return Gap.UNAVAILABLE;
        return new Content(
                new ItemContent(address.item(), view.version(), parts),
                Set.of(),
                view.discussion().partial() && address.member().isEmpty()
                        ? Optional.of(Gap.INCOMPLETE)
                        : Optional.empty());
    }

    @Override
    public ImageRead image(ItemAccess<Scope> access, Address address) {
        if (!FILES.equals(address.part())
                || address.version().isEmpty()
                || address.member().isEmpty()) return Gap.UNSUPPORTED;
        return checked(access, address.item())
                .<ImageRead>map(v -> files.image(v, address))
                .orElse(Gap.REFUSED);
    }

    static String visibleText(String text) {
        return MENTION.matcher(text).replaceAll("@someone");
    }

    static ItemContent.Byline byline(View view, Message message) {
        var writer = new PersonIdentity(
                view.row().server(), message.author(), view.row().team());
        String name = message.authorName();
        return new ItemContent.Byline(
                writer,
                name == null || name.isBlank() || name.strip().equals(message.author()) ? null : visibleText(name),
                message.sentAt(),
                view.version());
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
        return new Address(KIND, item, MESSAGES, Optional.empty(), Optional.empty());
    }

    Optional<ItemContent> get(ItemAccess<Scope> access, String item) {
        return open(access, root(item)) instanceof Content content ? Optional.of(content.value()) : Optional.empty();
    }

    List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return selections.list(access, 0, offset, limit).stream()
                .flatMap(row -> get(access, Long.toString(row.item())).stream())
                .toList();
    }

    long count(ItemAccess<Scope> access) {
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
        } else {
            var address = query instanceof Search search ? search.root() : ((Follow) query).root();
            if (!(open(access, address) instanceof Content content)) return gap(Gap.REFUSED);
            if (query instanceof Search search) {
                for (var part : content.value().parts())
                    if (matches(part.content(), search.text())) {
                        var match = new Address(
                                KIND,
                                address.item(),
                                address.part(),
                                Optional.of(part.place()),
                                Optional.of(content.value().version()));
                        items.add(match);
                        passages.put(match, List.of(content.authorsOf(part.place())));
                    }
                if (content.gap().isEmpty() && page.offset() == 0 && items.size() <= page.limit())
                    complete = Optional.of(content.value().version());
            } else return gap(Gap.UNSUPPORTED);
        }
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

    private static boolean matches(String value, String text) {
        return value.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
    }

    private static Candidates gap(Gap gap) {
        return new Candidates(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
    }

    static Optional<ItemContent.Destination> destination(URI link) {
        var match = PERMALINK.matcher(link.getRawPath());
        if (!match.matches()) return Optional.empty();
        var stamp = match.group(2) + "." + match.group(3);
        return Optional.of(new ItemContent.Destination(
                match.group(1) + "/" + stamp, MESSAGES, Optional.empty(), Optional.of(stamp), Optional.empty()));
    }

    Optional<Target> parse(ItemAccess<Scope> access, URI link) {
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
                .map(v -> new Target(root(Long.toString(v.row().item())).at(v.version()), Optional.of(stamp)));
    }

    URI link(ItemAccess<Scope> access, Target target) {
        var address = target.address();
        var view = checked(access, address.item()).orElseThrow(SecurityException::new);
        if (visibility(access, address).isEmpty()) throw new SecurityException();
        var stamp = target.place()
                .or(() -> address.member())
                .orElse(view.row().root())
                .split("/", 2)[0];
        return view.discussion().messages().stream()
                .filter(m -> stamp.equals(m.ts()))
                .map(Message::url)
                .filter(Objects::nonNull)
                .map(URI::create)
                .findFirst()
                .orElseThrow(SecurityException::new);
    }
}
