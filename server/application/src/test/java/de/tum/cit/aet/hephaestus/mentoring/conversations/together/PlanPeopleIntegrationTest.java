package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Update;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A person claims an account that a plan names, and a person whom plans name is erased. */
class PlanPeopleIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private VerifiedAccountAbsorption absorption;

    private static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID P3 = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private List<PersonDataCatalog.ConversationStores> catalogs;

    @Autowired
    private TogetherCalls together;

    @Autowired
    private SharedEventRecorder recorder;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** Reads and writes the rows of every workspace, which the application cannot. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    private long ws;
    private long item;
    private long sourceConnection;
    private long maya;
    private long jonas;
    private String work;

    @BeforeEach
    void setUpItem() {
        ProviderUser author = persistUser("people-maya");
        ws = createWorkspace("people", "Hephaestus", "people-org", AccountType.ORG, author)
                .getId();
        maya = accountId(author);
        jonas = accountId(persistUser("people-jonas"));
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id IN (?,?)", maya, jonas);
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        sourceConnection = WorkFixtures.active(ws, selectedKind);
        item = WorkFixtures.supply(ws, sourceConnection, selectedKind, "7101", null)
                .itemId();
        work = Sessions.shared(item);
    }

    @Test
    void shouldGiveTheEntriesOfAnUnclaimedAccountToThePersonWhoClaimsIt() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long unclaimed = people.ensureHuman(identity, "Not signed in yet").requireAccountId();
        String before = People.toolAccount(unclaimed);
        review(found(P1, before), found(P2, People.person(jonas)));
        assertThat(send("w1", new EntryKey(P1, before, Place.WORK), key(P2, jonas, Place.WORK)))
                .isInstanceOf(Done.class);

        together.appears(ws, work, List.of(before, People.person(jonas)));

        absorption.absorbUnclaimed(verifiedClaim(maya, unclaimed, identity));

        assertThat(subjectsOf(work)).containsExactlyInAnyOrder(People.person(maya), People.person(jonas));
        assertThat(told(work))
                .extracting(SessionSubject::subject, SessionSubject::now)
                .containsExactly(tuple(before, People.person(maya)));

        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state)
                .contains(
                        tuple(key(P1, maya, Place.WORK), Entry.State.SAYING),
                        tuple(key(P2, jonas, Place.WORK), Entry.State.SAYING));
        assertThat(textsOnTheItem()).noneMatch(text -> text.contains(before));
        // The send that had started for the account ends on the person's entry, and it is told only once.
        sends.attempt(ws, item, "w1");
        sends.receipt(ws, item, "w1", "comment-1", List.of());
        assertThat(plans.picture(ws, item).entries())
                .filteredOn(entry -> entry.key().person().equals(People.person(maya)))
                .extracting(Entry::key, Entry::state)
                .containsExactly(tuple(key(P1, maya, Place.WORK), Entry.State.SAID));
    }

    /** The comment tells jonas, and it can show words of somebody who had not signed in yet. */
    @Test
    void shouldFindTheCommentThatRestsOnAnUnclaimedAccountByThePersonWhoClaimsIt() {
        var identity = notSignedInYet();
        long unclaimed = people.ensureHuman(identity, "Not signed in yet").requireAccountId();
        review(found(P1, People.person(jonas)));
        assertThat(send("w1", key(P1, jonas, Place.WORK))).isInstanceOf(Done.class);
        owner.update(
                "UPDATE send_intent SET writer_account_ids = ARRAY[?]::bigint[] WHERE item_id = ?", unclaimed, item);

        absorption.absorbUnclaimed(verifiedClaim(maya, unclaimed, identity));

        assertThat(owner.queryForList(
                        "SELECT unnest(writer_account_ids) FROM send_intent WHERE item_id = ?", Long.class, item))
                .containsExactly(maya);
    }

    /** A text about a Finding keeps the work outside this item only. Every other text keeps all that its sender saw. */
    @Test
    void shouldKeepWhatATextCanRestOn() {
        var looked = Set.of(Looked.item(item), Looked.item(item + 1), Looked.code(item + 2));
        review(found(P1, People.person(jonas)), found(P2, People.person(maya)));

        assertThat(sends.send(ws, item, looking("finding", looked, key(P1, jonas, Place.WORK))))
                .isInstanceOf(Done.class);
        assertThat(sends.send(ws, item, looking("answer", looked))).isInstanceOf(Done.class);
        assertThat(sends.send(ws, item, looking("blind", null))).isInstanceOf(Done.class);
        assertThat(sends.send(ws, item, looking("blind-finding", null, key(P2, maya, Place.WORK))))
                .isInstanceOf(Done.class);

        assertThat(lookedOf("finding")).containsExactly(Looked.item(item + 1));
        assertThat(lookedOf("answer")).containsExactlyInAnyOrderElementsOf(looked);
        assertThat(lookedOf("blind")).containsExactly(Looked.unknown(ws));
        assertThat(lookedOf("blind-finding")).containsExactly(Looked.unknown(ws));
    }

    private Send looking(String key, @Nullable Set<String> looked, EntryKey... covers) {
        return new Send(
                key,
                work,
                Intent.Kind.TELL,
                List.of(covers),
                List.of(),
                plans.picture(ws, item).n(),
                "Some words.",
                List.of(),
                Stream.of(covers).collect(Collectors.toMap(Function.identity(), _ -> "Some words.")),
                looked);
    }

    private List<String> lookedOf(String key) {
        return owner.query(
                "SELECT unnest(looked) FROM send_intent WHERE item_id = ? AND intent_key = ?",
                (row, _) -> Objects.requireNonNull(row.getString(1)),
                item,
                key);
    }

    /** Both accounts were to be told the same problem on the work, and only one of them was told. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepWhatWasToldWhenThePersonHasAnEntryForTheSameProblem(boolean toldAsUnclaimed) {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long unclaimed = people.ensureHuman(identity, "Not signed in yet").requireAccountId();
        String before = People.toolAccount(unclaimed);
        review(PlanUpdates.said(P1, Told.onWork(before), Told.onWork(People.person(maya))));
        assertThat(send("w1", new EntryKey(P1, toldAsUnclaimed ? before : People.person(maya), Place.WORK)))
                .isInstanceOf(Done.class);
        sends.attempt(ws, item, "w1");
        sends.receipt(ws, item, "w1", "comment-1", List.of());

        absorption.absorbUnclaimed(verifiedClaim(maya, unclaimed, identity));

        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state, Entry::receipt, Entry::elsewhere)
                .containsExactlyInAnyOrder(
                        tuple(key(P1, maya, Place.WORK), Entry.State.SAID, "comment-1", false),
                        tuple(key(P1, maya, Place.PRIVATE), Entry.State.CLOSED, null, true));
        assertThat(textsOnTheItem()).noneMatch(text -> text.contains(before));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecognizeAQuietRequestAndAWriterOnlyForThePersonItNames(boolean quiet) {
        var touch = quiet ? Touch.quiet(People.person(maya)) : Touch.person(maya);
        String query = "SELECT public.plan_text_names(?, ARRAY[?]::text[])";
        assertThat(owner.queryForObject(query, Boolean.class, touch, People.person(maya)))
                .isTrue();
        assertThat(owner.queryForObject(query, Boolean.class, touch, People.person(jonas)))
                .isFalse();
        assertThat(owner.queryForObject(query, Boolean.class, touch + "0", People.person(maya)))
                .isFalse();
    }

    @Test
    void shouldLeaveNoNameOfAnUnclaimedAccountWhoseEntriesAreGone() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        String before = People.toolAccount(
                people.ensureHuman(identity, "Not signed in yet").requireAccountId());
        review(found(P1, before), found(P2, People.person(jonas)));
        assertThat(send("w1", new EntryKey(P1, before, Place.WORK), key(P2, jonas, Place.WORK)))
                .isInstanceOf(Done.class);
        owner.update("DELETE FROM feedback_delivery WHERE item_id = ? AND person = ?", item, before);

        absorption.absorbUnclaimed(verifiedClaim(maya, People.anyAccount(before), identity));

        assertThat(textsOnTheItem())
                .noneMatch(text -> text.contains(before))
                .contains(Touch.quiet(People.person(maya)));
    }

    @Test
    void shouldLeaveNothingOfAnErasedPersonAndKeepWhatTheOthersAreTold() {
        String personal = Sessions.personal(ws, maya);
        review(found(P1, People.person(maya)), found(P2, People.person(jonas)), found(P3, People.toolAccount(maya)));
        assertThat(send("w1", key(P1, maya, Place.WORK), key(P2, jonas, Place.WORK)))
                .isInstanceOf(Done.class);
        assertThat(send("w2", new EntryKey(P3, People.toolAccount(maya), Place.WORK)))
                .isInstanceOf(Done.class);
        var quietUntil = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        plans.quiet(ws, "q1", personal, maya, quietUntil);
        owner.update("""
                INSERT INTO item_news(item_id,workspace_id,n,news_id,what,touches,stops)
                VALUES(?,?,1000,'question','comment_added',ARRAY['thread:9',?,?],'ONCE')
                """, item, ws, Touch.person(maya), Touch.person(jonas));
        owner.update("""
                INSERT INTO agreed_moment(id,workspace_id,item_id,connection_id,account_id,destination,cause_id,due_at,step,delivered)
                VALUES(gen_random_uuid(),?,?,?,?,'follow-up','later',now()+interval '2 days',gen_random_uuid()::text,false)
                """, ws, item, sourceConnection, maya);
        owner.update(
                "INSERT INTO feedback_delivery_ended_session(item_id,workspace_id,session) VALUES (?,?,?)",
                item,
                ws,
                personal);
        owner.update(
                "INSERT INTO session_item_read(item_id,workspace_id,session,n) VALUES (?,?,?,1)", item, ws, personal);
        owner.update("INSERT INTO send_pass(item_id,workspace_id,sender,n) VALUES (?,?,?,1)", item, ws, personal);
        together.appears(ws, work, List.of(People.person(maya), People.person(jonas)));
        owner.update(
                "INSERT INTO session_person(workspace_id,session,subject) VALUES (?,?,?)",
                ws,
                work,
                People.toolAccount(maya));
        together.appears(ws, personal, List.of(People.person(jonas)));
        var person = new PersonScope(maya, List.of(), List.of());

        assertThat(planStores())
                .hasSize(9)
                .allSatisfy(store -> transactions.executeWithoutResult(_ -> {
                    owners.ofJob(maya);
                    var selected = store.select(person);
                    assertThat(selected.rows()).as(store.store()).isNotEmpty();
                    var exported = store.export(selected, person);
                    assertThat(exported).as(store.store()).hasSameSizeAs(selected.rows());
                    if (store.store().equals("person_quiet")) {
                        assertThat(exported).singleElement().satisfies(row -> {
                            assertThat(Instant.parse(row.required("due_at").asString()))
                                    .isEqualTo(quietUntil);
                            assertThat(row.has("moment_id")).isFalse();
                        });
                    }
                    assertThat(store.erase(selected, person))
                            .as(store.store())
                            .isEqualTo(selected.rows().size());
                    assertThat(store.left(person).rows()).as(store.store()).isEmpty();
                }));

        assertThat(textsOnTheItem())
                .noneMatch(text -> text.contains("|" + maya + "|")
                        || text.contains(People.toolAccount(maya))
                        || text.contains(personal)
                        || text.contains("quiet:" + maya)
                        || text.equals(Touch.person(maya))
                        || text.startsWith(maya + " wants"))
                .contains("thread:9", Touch.person(jonas));
        assertThat(subjectsOf(work)).containsExactly(People.person(jonas));
        assertThat(subjectsOf(personal)).isEmpty();
        assertThat(told(work))
                .extracting(SessionSubject::subject, SessionSubject::now)
                .containsExactlyInAnyOrder(tuple(People.person(maya), null), tuple(People.toolAccount(maya), null));
        // The person's personal session ends as a whole.
        assertThat(told(personal)).isEmpty();
        Picture left = plans.picture(ws, item);
        assertThat(left.problems()).extracting(Problem::id).containsExactly(P2);
        sends.attempt(ws, item, "w1");
        sends.receipt(ws, item, "w1", "comment-1", List.of());
        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state)
                .contains(tuple(key(P2, jonas, Place.WORK), Entry.State.SAID));
        assertThat(owner.queryForList("SELECT intent_key FROM send_intent WHERE item_id = ?", String.class, item))
                .containsExactly("w1");
    }

    /** Only the note of the erased person, who stood between the two others, is missing on the work. */
    @Test
    void shouldSettleTheOthersByTheirOwnPartsAfterAPersonOfTheSendIsErased() {
        long lena = sendToThree();

        eraseFromSends(maya);

        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::covers, Intent::parts)
                .containsExactly(
                        List.of(key(P1, jonas, Place.WORK), key(P3, lena, Place.WORK)),
                        List.of(List.of("n0"), List.of("n2")));
        sends.receipt(ws, item, "w1", "comment-1", List.of("n1"));
        assertThat(plans.picture(ws, item).entries())
                .filteredOn(entry ->
                        entry.key().place() == Place.WORK && !entry.key().equals(key(P2, maya, Place.WORK)))
                .extracting(Entry::state, Entry::receipt)
                .containsExactly(tuple(Entry.State.SAID, "comment-1"), tuple(Entry.State.SAID, "comment-1"));
        assertThat(sendNotes("w2", key(P3, lena, Place.WORK)))
                .as("nothing is sent a second time")
                .isInstanceOf(Answer.Refused.class);
    }

    /** An empty text for each person says that nobody knows which part of the comment told whom. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSettleASendOfTheUpgradeForThePeopleWhoAreLeft(boolean sent) {
        long lena = sendToThree();
        owner.update("UPDATE send_intent SET parts = ARRAY['','',''] WHERE item_id = ?", item);

        eraseFromSends(maya);
        assertThat(sends.hold(ws, item, "w1").orElseThrow().parts()).isEqualTo(List.of(List.of(), List.of()));
        sends.settle(ws, item, "w1", jonas, sent);

        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state)
                .contains(
                        tuple(key(P1, jonas, Place.WORK), sent ? Entry.State.SAID : Entry.State.PLANNED),
                        tuple(key(P3, lena, Place.WORK), sent ? Entry.State.SAID : Entry.State.PLANNED));
        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::state, Intent::receipt)
                .containsExactly(
                        sent ? Intent.State.CONFIRMED : Intent.State.NOT_ATTEMPTED, sent ? "seen by a person" : null);
    }

    /** One comment tells the unclaimed account and its person the same problem, each in a note of its own. */
    @Test
    void shouldKeepThePartsOfBothWhenAClaimMakesOneEntryOfTwo() {
        var identity = notSignedInYet();
        long unclaimed = sendToAnUnclaimedAccountAndItsPerson(identity);

        absorption.absorbUnclaimed(verifiedClaim(maya, unclaimed, identity));

        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::covers, Intent::parts)
                .containsExactly(
                        List.of(key(P1, maya, Place.WORK), key(P2, jonas, Place.WORK)),
                        List.of(List.of("n0", "n1"), List.of("n2")));
        sends.receipt(ws, item, "w1", "comment-1", List.of("n0", "n2"));
        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state)
                .contains(
                        tuple(key(P1, maya, Place.WORK), Entry.State.SAID),
                        tuple(key(P2, jonas, Place.WORK), Entry.State.PLANNED));
    }

    /** As above, for a comment from before the upgrade: nobody knows which part told whom, also after the claim. */
    @Test
    void shouldSettleASendOfTheUpgradeAfterAClaimMakesOneEntryOfTwo() {
        var identity = notSignedInYet();
        long unclaimed = sendToAnUnclaimedAccountAndItsPerson(identity);
        sends.uncertain(ws, item, "w1");
        owner.update("UPDATE send_intent SET parts = ARRAY['','',''] WHERE item_id = ?", item);

        absorption.absorbUnclaimed(verifiedClaim(maya, unclaimed, identity));

        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::covers, Intent::parts)
                .containsExactly(
                        List.of(key(P1, maya, Place.WORK), key(P2, jonas, Place.WORK)), List.of(List.of(), List.of()));
        sends.settle(ws, item, "w1", jonas, true);
        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state)
                .contains(
                        tuple(key(P1, maya, Place.WORK), Entry.State.SAID),
                        tuple(key(P2, jonas, Place.WORK), Entry.State.SAID));
    }

    /** An administrator looked at the work and said that the comment is there. The comment is about somebody else. */
    @Test
    void shouldTakeOnlyTheNameOfAPersonWhoConfirmedACommentAboutSomebodyElse() {
        review(found(P1, People.person(maya)));
        assertThat(send("w1", key(P1, maya, Place.WORK))).isInstanceOf(Done.class);
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
        sends.settle(ws, item, "w1", jonas, true);
        assertThat(removalsOutside(maya)).as("the comment is about them").hasSize(1);

        assertThat(removalsOutside(jonas)).isEmpty();
        assertThat(eraseFromSends(jonas)).as("their export has the row").isEqualTo(1);
        assertThat(eraseFromSends(jonas)).isZero();

        assertThat(removalsOutside(maya)).hasSize(1);
        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::state, Intent::receipt, Intent::covers)
                .containsExactly(Intent.State.CONFIRMED, "seen by a person", List.of(key(P1, maya, Place.WORK)));
        assertThat(plans.picture(ws, item).entries())
                .filteredOn(entry -> entry.key().equals(key(P1, maya, Place.WORK)))
                .extracting(Entry::state, Entry::receipt)
                .containsExactly(tuple(Entry.State.SAID, "seen by a person"));
        assertThat(sends.settled(ws, item).get(key(P1, maya, Place.WORK)))
                .satisfies(settled -> assertThat(settled.by()).isNull());
    }

    @Test
    void shouldGiveTheEntriesOfAnAccountToItsPersonAtTheFirstSignIn() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long unclaimed = people.ensureHuman(identity, "Not signed in yet").requireAccountId();
        String before = People.toolAccount(unclaimed);
        String person = People.person(unclaimed);
        review(found(P1, before));
        together.appears(ws, work, List.of(before));

        assertThat(people.claim(identity)).isEqualTo(unclaimed);

        assertThat(plans.picture(ws, item).entries())
                .extracting(entry -> entry.key().person())
                .containsOnly(person);
        assertThat(owner.queryForList("SELECT account_id FROM feedback_delivery WHERE item_id = ?", Long.class, item))
                .containsOnly(unclaimed);
        assertThat(textsOnTheItem()).noneMatch(text -> text.contains(before));
        assertThat(subjectsOf(work)).containsExactly(person);
        assertThat(told(work))
                .extracting(SessionSubject::subject, SessionSubject::now)
                .containsExactly(tuple(before, person));
    }

    @Test
    void shouldCorrectASessionThatNotesAnAccountUnderItsFormerName() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long joined = people.ensureHuman(identity, "Not signed in yet").requireAccountId();
        absorption.absorbUnclaimed(verifiedClaim(maya, joined, identity));

        together.appears(ws, work, List.of(People.toolAccount(jonas), People.toolAccount(joined)));

        assertThat(subjectsOf(work)).containsExactly(People.person(jonas));
        // Nothing says any more who took over the joined account, so the session forgets that note.
        assertThat(told(work))
                .extracting(SessionSubject::subject, SessionSubject::now)
                .containsExactlyInAnyOrder(
                        tuple(People.toolAccount(jonas), People.person(jonas)),
                        tuple(People.toolAccount(joined), null));
    }

    @Test
    void shouldTellASessionThatNotesSomebodyWhoseRemovalStartedToForgetThem() {
        jdbc.update("UPDATE account SET status='DELETING', deleted_at=now() WHERE id=?", maya);

        together.appears(ws, work, List.of(People.person(maya), People.person(jonas)));

        assertThat(subjectsOf(work)).containsExactly(People.person(jonas));
        assertThat(told(work))
                .extracting(SessionSubject::subject, SessionSubject::now)
                .containsExactly(tuple(People.person(maya), null));
    }

    private List<@Nullable String> subjectsOf(String session) {
        return owner.queryForList(
                "SELECT subject FROM session_person WHERE workspace_id = ? AND session = ?", String.class, ws, session);
    }

    private List<SessionSubject> told(String session) {
        return recorder.stream(SessionSubject.class, SessionSubject::session, session)
                .toList();
    }

    /** Every text of the item's rows that can name a person or a session. */
    private List<String> textsOnTheItem() {
        List<String> texts = new ArrayList<>();
        for (String sql : List.of(
                "SELECT person FROM feedback_delivery WHERE item_id = ?",
                "SELECT unnest(covers || depends_on || by_session) FROM send_intent WHERE item_id = ?",
                "SELECT unnest(touches || news_id || what || by_session) FROM item_news WHERE item_id = ?",
                "SELECT session FROM feedback_delivery_ended_session WHERE item_id = ?",
                "SELECT session FROM session_item_read WHERE item_id = ?",
                "SELECT sender FROM send_pass WHERE item_id = ?")) {
            texts.addAll(owner.query(sql, (row, _) -> Objects.requireNonNullElse(row.getString(1), ""), item));
        }
        return texts;
    }

    private void review(Update... updates) {
        plans.reviewCompleted(ws, item, UUID.randomUUID(), "review-1", "A", List.of(updates));
    }

    private static Update found(UUID problem, String person) {
        return PlanUpdates.said(problem, Told.onWork(person));
    }

    private Answer<Intent> send(String key, EntryKey... covers) {
        Map<EntryKey, String> words = new LinkedHashMap<>();
        for (EntryKey cover : covers) {
            words.put(cover, "words of " + cover.problem());
        }
        return sends.send(
                ws,
                item,
                new Send(
                        key,
                        work,
                        Intent.Kind.TELL,
                        List.of(covers),
                        List.of(Touch.quiet(covers[0].person())),
                        plans.picture(ws, item).n(),
                        String.join(". ", words.values()),
                        List.of(),
                        words,
                        Set.of()));
    }

    /** Sends one comment with a note for jonas, one for maya and one for a third person, and nobody can prove it. */
    private long sendToThree() {
        long lena = accountId(persistUser("people-lena"));
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id = ?", lena);
        review(found(P1, People.person(jonas)), found(P2, People.person(maya)), found(P3, People.person(lena)));
        assertThat(sendNotes("w1", key(P1, jonas, Place.WORK), key(P2, maya, Place.WORK), key(P3, lena, Place.WORK)))
                .isInstanceOf(Done.class);
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
        return lena;
    }

    private PersonIdentity notSignedInYet() {
        return new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
    }

    /** Sends one comment with a note for the unclaimed account, one for maya, its person, and one for jonas. */
    private long sendToAnUnclaimedAccountAndItsPerson(PersonIdentity identity) {
        long unclaimed = people.ensureHuman(identity, "Not signed in yet").requireAccountId();
        String before = People.toolAccount(unclaimed);
        review(
                PlanUpdates.said(P1, Told.onWork(before), Told.onWork(People.person(maya))),
                found(P2, People.person(jonas)));
        assertThat(sendNotes(
                        "w1",
                        new EntryKey(P1, before, Place.WORK),
                        key(P1, maya, Place.WORK),
                        key(P2, jonas, Place.WORK)))
                .isInstanceOf(Done.class);
        sends.attempt(ws, item, "w1");
        return unclaimed;
    }

    /** As {@link #send}, with one note for each entry: the first is told by the part n0. */
    private Answer<Intent> sendNotes(String key, EntryKey... covers) {
        Map<EntryKey, String> words = new LinkedHashMap<>();
        for (EntryKey cover : covers) {
            words.put(cover, "words of " + cover.text());
        }
        return sends.send(
                ws,
                item,
                new Send(
                        key,
                        work,
                        Intent.Kind.TELL,
                        List.of(covers),
                        List.of(),
                        plans.picture(ws, item).n(),
                        "Some notes.",
                        words.values().stream()
                                .map(text -> new ItemSends.Note(text, new Where("src/a.ts", 1, null)))
                                .toList(),
                        words,
                        Set.of()));
    }

    @Test
    void shouldLeaveACommentForALaterPassUntilItsSelectionHasTheReceipt() {
        review(found(P1, People.person(maya)));
        assertThat(send("w1", key(P1, maya, Place.WORK))).isInstanceOf(Done.class);
        var person = new PersonScope(maya, List.of(), List.of());
        var store = sendStore();
        var before = Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(maya);
            return store.select(person);
        }));
        assertThat(store.externalDeliveries(before)).isEmpty();
        sends.attempt(ws, item, "w1");
        assertThatThrownBy(() -> removalsOutside(maya)).isInstanceOf(PersonDataCopyUnresolved.class);
        assertThatThrownBy(() -> eraseFromSends(maya))
                .as("only the receipt says where the comment is")
                .isInstanceOf(PersonDataStillRemoving.class);
        sends.receipt(ws, item, "w1", "comment-1", List.of());
        assertThatThrownBy(() -> transactions.executeWithoutResult(_ -> {
                    owners.ofJob(maya);
                    store.erase(before, person);
                }))
                .isInstanceOf(PersonDataStillRemoving.class);
        assertThat(removalsOutside(maya)).hasSize(1);
    }

    /** A comment whose receipt comes first gets its place on the list, so the erasure waits for its next pass. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLetAnErasureAndAReceiptEndTheSameSend(boolean erasureFirst) {
        review(found(P1, People.person(maya)));
        send("w1", key(P1, maya, Place.WORK));
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
        Supplier<Boolean> erasure = () -> {
            try {
                eraseFromSends(maya);
                return true;
            } catch (PersonDataStillRemoving again) {
                return false;
            }
        };
        Supplier<Boolean> receipt = () -> sends.receipt(ws, item, "w1", "comment-1", List.of()) > 0;

        var met = erasureFirst
                ? meetings.meet(Tx.stopping(erasure, "erase_person_plan_rows"), Tx.running(receipt))
                : meetings.meet(Tx.stopping(receipt, "item_news_head"), Tx.running(erasure));

        assertThat(met.secondWaited()).isTrue();
        if (!erasureFirst) {
            assertThat(met.second()).as("the pass had not seen the receipt").isFalse();
            assertThat(removalsOutside(maya)).hasSize(1);
            eraseFromSends(maya);
        }
        assertThat(sends.find(ws, "w1")).isEmpty();
    }

    /** The comment is about two people. The answer waits while one of them is erased, and it writes nothing of them back. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotBringAnErasedPersonBackWithTheAnswerThatWaitedForTheErasure(boolean sent) {
        review(found(P1, People.person(maya)), found(P2, People.person(jonas)));
        assertThat(send("w1", key(P1, maya, Place.WORK), key(P2, jonas, Place.WORK)))
                .isInstanceOf(Done.class);
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");

        var met = meetings.meet(
                Tx.stopping(() -> erase(jonas, "feedback_delivery", "send_intent"), "erase_person_plan_rows"),
                Tx.running(() -> Objects.requireNonNull(transactions.execute(_ -> {
                    // The page of the plan looks up the send first, in the same transaction.
                    assertThat(sends.find(ws, "w1")).isPresent();
                    return sends.settle(ws, item, "w1", maya, sent);
                }))));

        assertThat(met.secondWaited()).isTrue();
        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::state, Intent::covers)
                .containsExactly(
                        sent ? Intent.State.CONFIRMED : Intent.State.NOT_ATTEMPTED, List.of(key(P1, maya, Place.WORK)));
        assertThat(plans.picture(ws, item).entries())
                .extracting(entry -> entry.key().person())
                .containsOnly(People.person(maya));
        assertThat(plans.picture(ws, item).entries())
                .filteredOn(entry -> entry.key().equals(key(P1, maya, Place.WORK)))
                .extracting(Entry::state)
                .containsExactly(sent ? Entry.State.SAID : Entry.State.PLANNED);
    }

    /** Erases the person from these stores in one transaction, in their order. */
    private int erase(long account, String... stores) {
        var person = new PersonScope(account, List.of(), List.of());
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            for (String name : stores) {
                var store = planStores().stream()
                        .filter(one -> one.store().equals(name))
                        .findFirst()
                        .orElseThrow();
                store.erase(store.select(person), person);
            }
            return stores.length;
        }));
    }

    private List<ExternalDelivery> removalsOutside(long account) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            var store = sendStore();
            return store.externalDeliveries(store.select(new PersonScope(account, List.of(), List.of())));
        }));
    }

    /** Erases the person from the sends, and returns how many rows their export had. */
    private int eraseFromSends(long account) {
        var person = new PersonScope(account, List.of(), List.of());
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            var store = sendStore();
            var selected = store.select(person);
            int exported = store.export(selected, person).size();
            store.erase(selected, person);
            return exported;
        }));
    }

    private List<PersonRows> planStores() {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(PersonRows.class::isInstance)
                .map(PersonRows.class::cast)
                // The quiet period reads its due date from the moment.
                .sorted(Comparator.comparing(store -> store.store().equals("agreed_moment")))
                .toList();
    }

    private PersonDataCatalog.Store sendStore() {
        return planStores().stream()
                .filter(one -> one.store().equals("send_intent"))
                .findFirst()
                .orElseThrow();
    }

    private static EntryKey key(UUID problem, long person, Place place) {
        return new EntryKey(problem, People.person(person), place);
    }
}
