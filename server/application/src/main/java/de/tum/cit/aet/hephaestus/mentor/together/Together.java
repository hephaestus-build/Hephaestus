package de.tum.cit.aet.hephaestus.mentor.together;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.ItemReaders;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The operations of {@code runtime/src/together/contract.ts} as a session calls them. The caller has checked that the
 * session is the one that asks. This class refuses a request that names another session as its author.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class Together implements TogetherCalls {
    private static final String MENTOR = "mentor:";
    private static final String WORK = "work:";
    private static final Pattern WORD_START = Pattern.compile("_([a-z])");

    private final ItemPlans plans;
    private final SessionItemReadRepository reads;
    private final SessionPersonRepository appearances;
    private final ItemReaders readers;
    private final Removals removals;
    private final de.tum.cit.aet.hephaestus.accounts.people.People accounts;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional
    public JsonNode call(long workspaceId, String session, String op, String key, JsonNode request) {
        Long owner = personOf(workspaceId, session);
        // Before any lock of an item: an erasure holds the person and then takes the items of their plan.
        if (owner != null && !removals.holdForAccount(owner, Removals.AccountWrite.RECORD)) {
            throw new SecurityException("denied");
        }
        return switch (op) {
            case "inbox" -> inbox(workspaceId, own(session, request, "session"));
            case "read" -> read(workspaceId, own(session, request, "session"), request);
            case "look" -> look(workspaceId, own(session, request, "session"), request.required("matter"));
            case "person" -> person(workspaceId, own(session, request, "session"), request);
            case "removed" -> {
                own(session, request, "session");
                yield removed(workspaceId, request);
            }
            case "advise" -> advise(workspaceId, own(session, request, "mentor"), request);
            case "take" -> take(workspaceId, own(session, request, "mentor"), request);
            case "spoken" -> spoken(workspaceId, own(session, request, "mentor"), request);
            case "leave" -> leave(workspaceId, own(session, request, "by"), request);
            case "quiet" -> quiet(workspaceId, own(session, request, "mentor"), request);
            default -> throw new IllegalArgumentException("invalid");
        };
    }

    @Override
    @Transactional(readOnly = true)
    public List<Boolean> opens(long workspaceId, String session, JsonNode circle, List<JsonNode> of) {
        List<Boolean> answers = new ArrayList<>(of.size());
        for (JsonNode source : of) {
            answers.add(opens(workspaceId, circle, source));
        }
        return answers;
    }

    @Override
    @Transactional
    public void appears(long workspaceId, String session, List<String> subjects) {
        List<Long> ids = subjects.stream().map(People::anyAccount).toList();
        removals.holdAccountsBeforeAdmission(ids);
        Set<Long> removed = removals.removedAccounts(ids);
        var known = accounts.findAll(ids);
        List<String> kept = new ArrayList<>();
        for (String subject : subjects) {
            long id = People.anyAccount(subject);
            var account = known.get(id);
            if (account == null || removed.contains(id)) {
                // The removal, or the claim that joined this account to another, has listed its sessions already.
                events.publishEvent(SessionSubject.erased(workspaceId, session, subject));
            } else if (account.active() && !subject.equals(People.person(id))) {
                // The person signed in before this session noted them.
                events.publishEvent(SessionSubject.claimed(workspaceId, session, subject, People.person(id)));
                kept.add(People.person(id));
            } else {
                kept.add(subject);
            }
        }
        appearances.add(workspaceId, session, kept.toArray(String[]::new));
    }

    private ObjectNode inbox(long workspaceId, String session) {
        ObjectNode inbox = json.createObjectNode();
        // Messages, tasks, briefings and proposals have no rows yet, so none can wait.
        for (String empty : List.of("proposals", "messages", "owed", "ends", "tasks", "briefings")) {
            inbox.putArray(empty);
        }
        ArrayNode news = inbox.putArray("news");
        for (SessionItemReadRepository.Followed followed : followed(workspaceId, session)) {
            List<News> unread = plans.since(workspaceId, followed.itemId(), session, followed.read());
            if (unread.isEmpty()) {
                continue;
            }
            Picture picture = plans.picture(workspaceId, followed.itemId());
            ObjectNode one = news.addObject();
            one.put("item", Long.toString(followed.itemId()));
            one.put("n", picture.n());
            one.put("revision", picture.revision());
            ArrayNode list = one.putArray("news");
            unread.forEach(piece -> list.add(news(piece)));
        }
        return inbox;
    }

    /** A work session follows its item. A Mentor follows the items whose plan has an entry for its person. */
    private List<SessionItemReadRepository.Followed> followed(long workspaceId, String session) {
        Long item = itemOf(session);
        if (item != null) {
            return reads.unreadOfItem(workspaceId, session, item);
        }
        Long person = personOf(workspaceId, session);
        if (person == null) {
            return List.of();
        }
        return reads.unreadOfPerson(workspaceId, session, person);
    }

    private ObjectNode read(long workspaceId, String session, JsonNode request) {
        for (JsonNode one : request.path("items")) {
            long item = item(one.required("item"));
            requireOn(workspaceId, session, item);
            reads.read(workspaceId, session, item, one.required("n").asLong());
        }
        return ok();
    }

    private ObjectNode look(long workspaceId, String session, JsonNode matter) {
        ObjectNode picture = json.createObjectNode();
        picture.set("matter", matter);
        picture.putArray("tasks");
        picture.putArray("open");
        if (!"item".equals(matter.path("kind").asString(""))) {
            return picture;
        }
        long itemId = item(matter.required("id"));
        requireOn(workspaceId, session, itemId);
        Picture plan = plans.picture(workspaceId, itemId);
        ObjectNode item = picture.putObject("item");
        item.put("n", plan.n());
        item.put("revision", plan.revision());
        ArrayNode problems = item.putArray("problems");
        for (Problem problem : plan.problems()) {
            ObjectNode one = problems.addObject();
            one.put("id", problem.id().toString());
            ArrayNode people = one.putArray("people");
            plan.entries().stream()
                    .filter(entry -> entry.key().problem().equals(problem.id()))
                    .map(entry -> entry.key().person())
                    .distinct()
                    .forEach(people::add);
            if (problem.personal()) {
                one.put("personal", true);
            }
            if (problem.serious()) {
                one.put("serious", true);
            }
            if (!problem.where().isEmpty()) {
                ArrayNode where = one.putArray("where");
                for (Where place : problem.where()) {
                    ObjectNode at = where.addObject();
                    at.put("path", place.path());
                    if (place.line() != null) {
                        at.put("line", place.line());
                    }
                    if (place.end() != null) {
                        at.put("end", place.end());
                    }
                }
            }
            if (!problem.names().isEmpty()) {
                ArrayNode names = one.putArray("names");
                problem.names().forEach(names::add);
            }
            one.put("state", lower(problem.state()));
            one.put("version", problem.version());
            one.put("revision", problem.revision());
        }
        ArrayNode entries = item.putArray("entries");
        for (Entry entry : plan.entries()) {
            ObjectNode one = entries.addObject();
            one.put("key", entry.key().text());
            one.put("problem", entry.key().problem().toString());
            one.put("person", entry.key().person());
            one.put("place", lower(entry.key().place()));
            one.put("state", lower(entry.state()));
            putIfPresent(one, "held", entry.held());
            putIfPresent(one, "receipt", entry.receipt());
            putIfTrue(one, "owes", entry.owes());
            putIfTrue(one, "tookBack", entry.tookBack());
            putIfTrue(one, "unsure", entry.unsure());
            putIfTrue(one, "elsewhere", entry.elsewhere());
            putIfPresent(one, "reason", entry.reason());
            Entry.Because because = entry.because();
            putIfPresent(one, "because", because == null ? null : lower(because));
        }
        ArrayNode advice = item.putArray("advice");
        for (Advice word : plan.advice()) {
            ObjectNode one = advice.addObject();
            one.put("mentor", Sessions.mentor(workspaceId, word.person()));
            one.put("person", People.person(word.person()));
            one.put("kind", lower(word.kind()));
            putIfPresent(one, "text", word.text());
            putIfPresent(one, "until", word.until());
            one.put("n", word.n());
        }
        return picture;
    }

    /** A person as the work session of an item sees them when it writes to them. */
    private ObjectNode person(long workspaceId, String session, JsonNode request) {
        long itemId = item(request.required("item"));
        if (!Sessions.work(itemId).equals(session)) {
            throw new SecurityException("denied");
        }
        String person = request.required("person").asString();
        Picture plan = plans.picture(workspaceId, itemId);
        Set<UUID> personal = new HashSet<>();
        plan.problems().stream().filter(Problem::personal).forEach(problem -> personal.add(problem.id()));
        ObjectNode picture = json.createObjectNode();
        picture.put("person", person);
        // Briefings and the person's earlier work have no rows yet.
        picture.putArray("points");
        Long account = People.account(person);
        Instant quietUntil = account == null ? null : plans.quietUntil(workspaceId, account);
        if (quietUntil != null) {
            picture.put("quietUntil", quietUntil.toString());
        }
        // What the person was asked on other work has no rows yet.
        picture.putArray("asked");
        ArrayNode said = picture.putArray("said");
        long own = 0;
        for (Entry entry : plan.entries()) {
            if (!entry.key().person().equals(person)) {
                continue;
            }
            if (personal.contains(entry.key().problem())) {
                own += 1;
            } else if (entry.state() == Entry.State.SAID || entry.state() == Entry.State.SAYING) {
                ObjectNode one = said.addObject();
                one.put("problem", entry.key().problem().toString());
                one.put("place", lower(entry.key().place()));
                one.put("state", lower(entry.state()));
            }
        }
        picture.putArray("history");
        picture.put("personal", own);
        return picture;
    }

    private ObjectNode removed(long workspaceId, JsonNode request) {
        appearances.forget(
                workspaceId, UUID.fromString(request.required("message").asString()));
        return ok();
    }

    private ObjectNode advise(long workspaceId, String mentor, JsonNode request) {
        long itemId = item(request.required("item"));
        requireOn(workspaceId, mentor, itemId);
        // Allowances have no rows yet, so only the conversation itself can release the words.
        boolean released = opens(
                workspaceId,
                json.createObjectNode().put("item", Long.toString(itemId)),
                request.required("conversation"));
        return answer(plans.advise(
                workspaceId,
                itemId,
                request.required("key").asString(),
                mentor,
                person(workspaceId, mentor),
                new ItemPlans.Word(
                        Advice.Kind.valueOf(request.required("kind").asString().toUpperCase(Locale.ROOT)),
                        text(request, "text"),
                        text(request, "until"),
                        released)));
    }

    private ObjectNode take(long workspaceId, String mentor, JsonNode request) {
        long itemId = item(request.required("item"));
        List<EntryKey> keys = new ArrayList<>();
        request.required("entries").forEach(entry -> keys.add(EntryKey.parse(entry.asString())));
        Answer<ItemPlans.Taken> taken = plans.take(
                workspaceId,
                itemId,
                mentor,
                request.required("token").asString(),
                keys,
                request.path("asked").asBoolean(false));
        ObjectNode answer = answer(taken);
        if (taken instanceof Answer.Done<ItemPlans.Taken> done) {
            ArrayNode takeBack = answer.putArray("takeBack");
            done.value().takeBack().forEach(key -> takeBack.add(key.text()));
            // The words and quotes of a problem are read from its results, which this class cannot reach yet.
            answer.putArray("evidence");
        }
        return answer;
    }

    private ObjectNode spoken(long workspaceId, String mentor, JsonNode request) {
        String text = switch (request.required("outcome").asString()) {
            case "said" -> request.required("text").asString();
            case "free" -> null;
            default -> throw new IllegalArgumentException("invalid");
        };
        long n = plans.spoken(
                workspaceId,
                item(request.required("item")),
                mentor,
                request.required("token").asString(),
                text);
        return json.createObjectNode().put("n", n);
    }

    private ObjectNode leave(long workspaceId, String by, JsonNode request) {
        long itemId = item(request.required("item"));
        return answer(plans.leave(
                workspaceId,
                itemId,
                by,
                EntryKey.parse(request.required("entry").asString()),
                request.required("reason").asString(),
                because(text(request, "because"))));
    }

    private static Entry.@Nullable Because because(@Nullable String name) {
        if (name == null) {
            return null;
        }
        for (Entry.Because one : Entry.Because.values()) {
            if (lower(one).equals(name)) {
                return one;
            }
        }
        throw new IllegalArgumentException("invalid");
    }

    private ObjectNode quiet(long workspaceId, String mentor, JsonNode request) {
        String until = text(request, "until");
        plans.quiet(
                workspaceId,
                request.required("key").asString(),
                mentor,
                person(workspaceId, mentor),
                until == null ? null : time(until));
        return ok();
    }

    /** What every step on a plan answers: the item's number, or why it was refused with the unread news. */
    private ObjectNode answer(Answer<?> answer) {
        ObjectNode one = json.createObjectNode();
        one.put("ok", answer instanceof Answer.Done<?>);
        one.put("n", answer.n());
        if (answer instanceof Answer.Refused<?> refused) {
            one.put("reason", lower(refused.reason()));
            ArrayNode news = one.putArray("news");
            refused.news().forEach(piece -> news.add(news(piece)));
        }
        return one;
    }

    /** A time, or a day, which begins at midnight UTC. */
    private static Instant time(String text) {
        try {
            return text.contains("T")
                    ? OffsetDateTime.parse(text).toInstant()
                    : LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("invalid", e);
        }
    }

    private static @Nullable String text(JsonNode request, String field) {
        JsonNode value = request.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    /** The person of a Mentor. Another session has none, so it may not do what only a Mentor does. */
    private static long person(long workspaceId, String mentor) {
        Long person = personOf(workspaceId, mentor);
        if (person == null) {
            throw new SecurityException("denied");
        }
        return person;
    }

    private boolean opens(long workspaceId, JsonNode circle, JsonNode source) {
        String kind = source.path("kind").asString("");
        if ("person".equals(kind) || "allowance".equals(kind)) {
            // A person's own release of their words, or an allowance that released this text.
            return true;
        }
        JsonNode sourceReaders = source.get("readers");
        if (sourceReaders != null) {
            return within(workspaceId, circle, sourceReaders);
        }
        if ("item".equals(kind) && circle.has("item")) {
            long place = item(circle.required("item"));
            long item = item(source.required("id"));
            return readers.readableByEveryReaderOf(workspaceId, place, List.of(item))
                    .contains(item);
        }
        return false;
    }

    /** Whether every reader of {@code circle} is a reader of {@code wider}, as far as the two say it themselves. */
    private boolean within(long workspaceId, JsonNode circle, JsonNode wider) {
        if (circle.has("people") && wider.has("people")) {
            Set<String> allowed = new HashSet<>();
            wider.required("people").forEach(person -> allowed.add(person.asString()));
            for (JsonNode person : circle.required("people")) {
                if (!allowed.contains(person.asString())) {
                    return false;
                }
            }
            return true;
        }
        if (circle.has("item") && wider.has("item")) {
            long place = item(circle.required("item"));
            long item = item(wider.required("item"));
            return readers.readableByEveryReaderOf(workspaceId, place, List.of(item))
                    .contains(item);
        }
        return circle.equals(wider);
    }

    /** A work session is on its item. A Mentor is on an item whose plan has an entry for its person. */
    private void requireOn(long workspaceId, String session, long itemId) {
        if (Sessions.work(itemId).equals(session)) {
            return;
        }
        Long person = personOf(workspaceId, session);
        String name = person == null ? null : People.person(person);
        boolean on = name != null
                && plans.picture(workspaceId, itemId).entries().stream()
                        .anyMatch(entry -> entry.key().person().equals(name));
        if (!on) {
            throw new SecurityException("denied");
        }
    }

    private static String own(String session, JsonNode request, String field) {
        if (!session.equals(request.required(field).asString())) {
            throw new SecurityException("denied");
        }
        return session;
    }

    private static @Nullable Long itemOf(String session) {
        return session.startsWith(WORK) ? Long.valueOf(session.substring(WORK.length())) : null;
    }

    /** The person of a Mentor's address in this workspace. Null for another kind of session or another workspace. */
    private static @Nullable Long personOf(long workspaceId, String session) {
        String prefix = MENTOR + workspaceId + "/";
        return session.startsWith(prefix) ? Long.valueOf(session.substring(prefix.length())) : null;
    }

    private static long item(JsonNode id) {
        try {
            return Long.parseLong(id.asString());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid", e);
        }
    }

    private ObjectNode news(News piece) {
        ObjectNode one = json.createObjectNode();
        one.put("n", piece.n());
        one.put("id", piece.id());
        one.put("what", piece.what());
        ArrayNode touches = one.putArray("touches");
        piece.touches().forEach(touches::add);
        one.put("stops", lower(piece.stops()));
        putIfPresent(one, "by", piece.by());
        return one;
    }

    private ObjectNode ok() {
        return json.createObjectNode().put("ok", true);
    }

    /** The name as the contract writes it: {@code NOT_IN_TEXT} is {@code notInText}. */
    private static String lower(Enum<?> value) {
        String name = value.name().toLowerCase(Locale.ROOT);
        return WORD_START.matcher(name).replaceAll(start -> start.group(1).toUpperCase(Locale.ROOT));
    }

    private static void putIfPresent(ObjectNode node, String field, @Nullable String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static void putIfTrue(ObjectNode node, String field, boolean value) {
        if (value) {
            node.put(field, true);
        }
    }
}
