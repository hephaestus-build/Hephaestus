package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemReaders;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import de.tum.cit.aet.hephaestus.reviews.review.contract.ReadableWork;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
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
 * The operations of {@code runtime/src/mentoring/sessions/together/contract.ts} as a session calls them. The caller has checked that the
 * session is the one that asks. This class refuses a request that names another session as its author.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class Together implements TogetherCalls {

    private enum Operation {
        INBOX,
        READ,
        LOOK,
        PERSON,
        REMOVED,
        TAKE,
        SPOKEN,
        SAY,
        LEAVE,
        QUIET
    }

    private static final Set<String> OPERATIONS =
            Arrays.stream(Operation.values()).map(PlanJson::lower).collect(Collectors.toCollection(TreeSet::new));

    /** The person asked for quiet in private, so it names neither them nor a time. */
    private static final String WAITS = "it waits; news on the item says when that changes";

    private final OwnerScope owners;
    private final ItemPlans plans;
    private final PersonalFeedback.Delivery delivery;
    private final PlanEntryRepository entries;
    private final SessionItemReadRepository reads;
    private final SessionPersonRepository appearances;
    private final ItemReaders readers;
    private final ReadableWork access;
    private final FindingWords findings;
    private final StoppedFindings stopped;
    private final OnWork work;
    private final ProductItemQuery items;
    private final Removals removals;
    private final de.tum.cit.aet.hephaestus.accounts.account.people.People accounts;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;

    @Override
    public Set<String> operations() {
        return OPERATIONS;
    }

    @Override
    @Transactional
    public JsonNode call(
            long workspaceId, String session, String op, String key, JsonNode request, @Nullable String model) {
        Long owner = Sessions.personOf(workspaceId, session);
        // Before any lock of an item: an erasure holds the person and then takes the items of their plan.
        if (owner != null && !removals.holdForAccount(owner, Removals.AccountWrite.RECORD)) {
            throw new SecurityException("denied");
        }
        owners.keepWorkspaceJob(workspaceId);
        return switch (Operation.valueOf(op.toUpperCase(Locale.ROOT))) {
            case INBOX -> inbox(workspaceId, own(session, request, "session"));
            case READ -> read(workspaceId, own(session, request, "session"), request);
            case LOOK -> look(workspaceId, own(session, request, "session"), request.required("matter"));
            case PERSON -> person(workspaceId, own(session, request, "session"), request);
            case REMOVED -> removed(workspaceId, own(session, request, "session"), request);
            case TAKE -> take(workspaceId, own(session, request, "personal"), request);
            case SPOKEN -> spoken(workspaceId, own(session, request, "personal"), request);
            case SAY -> say(workspaceId, own(session, request, "by"), request, model);
            case LEAVE -> leave(workspaceId, own(session, request, "by"), request);
            case QUIET -> quiet(workspaceId, own(session, request, "personal"), request);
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
        owners.keepWorkspaceJob(workspaceId);
        appearances.add(workspaceId, session, kept.toArray(String[]::new));
    }

    @Override
    @Transactional
    public void unfinished(long workspaceId, String session, String reason, List<String> items) {
        Long owner = Sessions.personOf(workspaceId, session);
        if (owner != null && !removals.holdForAccount(owner, Removals.AccountWrite.RECORD)) {
            return;
        }
        Long own = Sessions.itemOf(session);
        // In one order, so two Mentors that end at the same time do not wait for each other.
        for (long item :
                own == null ? new TreeSet<>(items.stream().map(Long::valueOf).toList()) : Set.of(own)) {
            plans.unfinished(workspaceId, item, session, reason);
            events.publishEvent(new SessionGaveUp(workspaceId, item, owner));
        }
    }

    private ObjectNode inbox(long workspaceId, String session) {
        ObjectNode inbox = json.createObjectNode();
        // Messages and tasks have no rows yet, so none can wait.
        for (String empty : List.of("messages", "owed", "ends", "tasks")) {
            inbox.putArray(empty);
        }
        ArrayNode news = inbox.putArray("news");
        List<SessionItemReadRepository.Followed> unreadItems = followed(workspaceId, session);
        Set<Long> open = open(
                workspaceId,
                session,
                unreadItems.stream()
                        .map(SessionItemReadRepository.Followed::itemId)
                        .collect(Collectors.toSet()));
        for (SessionItemReadRepository.Followed followed : unreadItems) {
            if (!open.contains(followed.itemId())) {
                // It stays unread, so it comes when the person can open the item again.
                continue;
            }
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
            unread.forEach(piece -> list.add(PlanJson.news(piece)));
        }
        return inbox;
    }

    /** A shared session follows its item. A personal session follows the items whose plan has an entry for its person. */
    private List<SessionItemReadRepository.Followed> followed(long workspaceId, String session) {
        Long item = Sessions.itemOf(session);
        if (item != null) {
            return reads.unreadOfItem(workspaceId, session, item);
        }
        Long person = Sessions.personOf(workspaceId, session);
        if (person == null) {
            return List.of();
        }
        return reads.unreadOfPerson(workspaceId, session, person);
    }

    private ObjectNode read(long workspaceId, String session, JsonNode request) {
        for (JsonNode one : request.path("items")) {
            long item = PlanJson.item(one.required("item"));
            requireOn(workspaceId, session, item);
            reads.read(workspaceId, session, item, one.required("n").asLong());
            events.publishEvent(
                    new SessionDecided(workspaceId, item, session, Sessions.personOf(workspaceId, session)));
        }
        return PlanJson.ok();
    }

    private ObjectNode look(long workspaceId, String session, JsonNode matter) {
        ObjectNode picture = json.createObjectNode();
        picture.set("matter", matter);
        picture.putArray("tasks");
        picture.putArray("open");
        if (!"item".equals(matter.path("kind").asString(""))) {
            return picture;
        }
        long itemId = PlanJson.item(matter.required("id"));
        requireOpen(workspaceId, session, itemId);
        Long person = Sessions.personOf(workspaceId, session);
        Picture plan = plans.picture(workspaceId, itemId).seenBy(person == null ? null : People.person(person));
        ObjectNode item = picture.putObject("item");
        // Only the session that writes on the work reads the words there. A personal session gets them when it takes an
        // entry.
        PlanJson.write(item, plan, person == null ? view(workspaceId, itemId, plan) : null);
        return picture;
    }

    private OnWork.View view(long workspaceId, long itemId, Picture plan) {
        var view = work.view(workspaceId, itemId, plan);
        Map<EntryKey, String> blocked = new LinkedHashMap<>(view.blocked());
        plans.waiting(workspaceId, plan).forEach(key -> blocked.put(key, WAITS));
        return new OnWork.View(view.findings(), blocked);
    }

    /** A person as the shared session of an item sees them when it writes to them. Nothing of it comes from private. */
    private ObjectNode person(long workspaceId, String session, JsonNode request) {
        long itemId = PlanJson.item(request.required("item"));
        if (!Sessions.shared(itemId).equals(session)) {
            throw new SecurityException("denied");
        }
        String person = request.required("person").asString();
        Picture plan = plans.picture(workspaceId, itemId).seenBy(null);
        ObjectNode picture = json.createObjectNode();
        picture.put("person", person);
        // What the person was asked on other work has no rows yet.
        picture.putArray("asked");
        ArrayNode said = picture.putArray("said");
        for (Entry entry : plan.entries()) {
            if (entry.key().person().equals(person)
                    && (entry.state() == Entry.State.SAID || entry.state() == Entry.State.SAYING)) {
                ObjectNode one = said.addObject();
                one.put("problem", entry.key().problem().toString());
                one.put("state", PlanJson.lower(entry.state()));
            }
        }
        picture.putArray("history");
        return picture;
    }

    private ObjectNode removed(long workspaceId, String session, JsonNode request) {
        String message = request.required("message").asString();
        if (request.hasNonNull("receipt")) {
            UUID receipt = UUID.fromString(request.required("receipt").asString());
            entries.forgetMessage(workspaceId, person(workspaceId, session), Place.PRIVATE, receipt.toString());
        }
        events.publishEvent(new SessionMessageRemoved(
                UUID.randomUUID(),
                workspaceId,
                session,
                request.required("conversation").asString(),
                message));
        return PlanJson.ok();
    }

    private ObjectNode take(long workspaceId, String personal, JsonNode request) {
        long itemId = PlanJson.item(request.required("item"));
        requireOpen(workspaceId, personal, itemId);
        List<EntryKey> keys = new ArrayList<>();
        request.required("entries").forEach(entry -> keys.add(EntryKey.parse(entry.asString())));
        Answer<ItemPlans.Taken> taken = plans.take(
                workspaceId,
                itemId,
                personal,
                request.required("token").asString(),
                keys,
                request.path("asked").asBoolean(false));
        ObjectNode answer = PlanJson.answer(taken);
        if (taken instanceof Answer.Done<ItemPlans.Taken> done) {
            ArrayNode takeBack = answer.putArray("takeBack");
            done.value().takeBack().forEach(key -> takeBack.add(key.text()));
            evidence(answer.putArray("evidence"), workspaceId, itemId, person(workspaceId, personal), keys);
        }
        return answer;
    }

    /**
     * The words of each Finding. An entry without readable words, or of a Workflow that is off, is left out, and so is
     * each entry of work that somebody keeps from AI.
     */
    private void evidence(ArrayNode evidence, long workspaceId, long itemId, long person, List<EntryKey> keys) {
        if (!items.readableByAi(workspaceId, Set.of(itemId)).contains(itemId)) return;
        Picture plan = plans.picture(workspaceId, itemId).seenBy(People.person(person));
        var taken = entries.of(workspaceId, itemId).stream().collect(Collectors.toMap(PlanEntry::key, entry -> entry));
        var newest = plans.newest(
                workspaceId, itemId, keys.stream().map(EntryKey::problem).toList());
        var versions = newest.values().stream().map(ItemPlans.Newest::version).toList();
        var words = findings.of(workspaceId, versions);
        var off = stopped.among(workspaceId, versions);
        for (EntryKey key : keys) {
            Problem problem = plan.problems().stream()
                    .filter(one -> one.id().equals(key.problem()))
                    .findFirst()
                    .orElseThrow();
            var finding = newest.get(key.problem());
            if (finding == null) continue;
            var said = words.get(finding.version());
            var entry = taken.get(key);
            if (said == null || off.contains(finding.version()) || entry == null || !entry.pin(finding.version()))
                continue;
            ObjectNode one = evidence.addObject();
            one.put("entry", key.text());
            PlanJson.problem(one.putObject("problem"), problem, plan);
            one.put(
                    "text",
                    said.explanation() == null ? said.statement() : said.statement() + "\n" + said.explanation());
            // Not everybody on the item may read a personal finding, so it does not name the item.
            ObjectNode source = one.putArray("sources").addObject();
            boolean personal = plan.onlyInPrivate(key.problem(), key.person());
            source.put("kind", personal ? "problem" : "item");
            source.put("id", personal ? key.problem().toString() : Long.toString(itemId));
        }
    }

    private ObjectNode spoken(long workspaceId, String personal, JsonNode request) {
        String text = switch (request.required("outcome").asString()) {
            case "said" -> request.required("text").asString();
            case "free" -> null;
            default -> throw new IllegalArgumentException("invalid");
        };
        long itemId = PlanJson.item(request.required("item"));
        var receipt = request.hasNonNull("receipt")
                ? UUID.fromString(request.required("receipt").asString())
                : null;
        var spoken = plans.spoken(
                workspaceId, itemId, personal, request.required("token").asString(), text, receipt);
        Long person = Sessions.personOf(workspaceId, personal);
        var at = spoken.confirmedAt();
        if (at != null
                && person != null
                && receipt != null
                && text != null
                && !text.isBlank()
                && request.path("startMessage").isBoolean()
                && request.path("startMessage").asBoolean())
            delivery.startMessage(workspaceId, person, receipt, itemId, at);
        events.publishEvent(new SessionDecided(workspaceId, itemId, personal, person));
        return json.createObjectNode().put("n", spoken.n());
    }

    private ObjectNode say(long workspaceId, String by, JsonNode request, @Nullable String model) {
        long itemId = PlanJson.item(request.required("item"));
        if (!Sessions.shared(itemId).equals(by)) {
            throw new SecurityException("denied");
        }
        JsonNode action = request.required("action");
        Map<String, String> inputs = new LinkedHashMap<>();
        action.required("input")
                .properties()
                .forEach(input -> inputs.put(input.getKey(), input.getValue().asString()));
        Answer<Intent> said = work.say(
                workspaceId,
                itemId,
                PlanJson.send(request),
                action.required("name").asString(),
                inputs,
                model);
        ObjectNode answer = PlanJson.answer(
                said instanceof Answer.Refused<Intent> refused && refused.reason() == Answer.Reason.QUIET
                        ? new Answer.Refused<Intent>(Answer.Reason.NOT_ALLOWED, refused.n(), refused.news(), WAITS)
                        : said);
        if (said instanceof Answer.Done<Intent> done) {
            PlanJson.intent(answer.putObject("intent"), done.value());
        }
        return answer;
    }

    private ObjectNode leave(long workspaceId, String by, JsonNode request) {
        long itemId = PlanJson.item(request.required("item"));
        return PlanJson.answer(plans.leave(
                workspaceId,
                itemId,
                by,
                EntryKey.parse(request.required("entry").asString()),
                request.required("reason").asString(),
                PlanJson.because(PlanJson.text(request, "because"))));
    }

    private ObjectNode quiet(long workspaceId, String personal, JsonNode request) {
        String until = PlanJson.text(request, "until");
        plans.quiet(
                workspaceId,
                request.required("key").asString(),
                personal,
                person(workspaceId, personal),
                until == null ? null : PlanJson.time(until));
        return PlanJson.ok();
    }

    /** The person of a personal session. Another session has none, so it may not do what only a personal session does. */
    private static long person(long workspaceId, String personal) {
        Long person = Sessions.personOf(workspaceId, personal);
        if (person == null) {
            throw new SecurityException("denied");
        }
        return person;
    }

    private boolean opens(long workspaceId, JsonNode circle, JsonNode source) {
        String kind = source.path("kind").asString("");
        if ("person".equals(kind)) {
            return true;
        }
        JsonNode sourceReaders = source.get("readers");
        if (sourceReaders != null) {
            return within(workspaceId, circle, sourceReaders);
        }
        if ("item".equals(kind) && circle.has("item")) {
            long place = PlanJson.item(circle.required("item"));
            long item = PlanJson.item(source.required("id"));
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
            long place = PlanJson.item(circle.required("item"));
            long item = PlanJson.item(wider.required("item"));
            return readers.readableByEveryReaderOf(workspaceId, place, List.of(item))
                    .contains(item);
        }
        return circle.equals(wider);
    }

    /** A shared session is on its item. A personal session is on an item whose plan has an entry for its person. */
    private void requireOn(long workspaceId, String session, long itemId) {
        if (Sessions.shared(itemId).equals(session)) {
            return;
        }
        Long person = Sessions.personOf(workspaceId, session);
        String name = person == null ? null : People.person(person);
        boolean on = name != null
                && plans.picture(workspaceId, itemId).entries().stream()
                        .anyMatch(entry -> entry.key().person().equals(name));
        if (!on) {
            throw new SecurityException("denied");
        }
    }

    /** As {@link #requireOn}, and the person of a personal session may open the item now. Both refusals are the same. */
    private void requireOpen(long workspaceId, String session, long itemId) {
        requireOn(workspaceId, session, itemId);
        if (!open(workspaceId, session, Set.of(itemId)).contains(itemId)) {
            throw new SecurityException("denied");
        }
    }

    /** Those of the items that the person of a personal session may open now. Not known is no. A shared session has no person. */
    private Set<Long> open(long workspaceId, String session, Set<Long> items) {
        Long person = Sessions.personOf(workspaceId, session);
        return person == null ? items : access.readableBy(workspaceId, person, items);
    }

    private static String own(String session, JsonNode request, String field) {
        if (!session.equals(request.required(field).asString())) {
            throw new SecurityException("denied");
        }
        return session;
    }
}
