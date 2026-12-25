package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.TeamMessagePersonDataCatalog;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a person-data erasure empties of a person's words in their team discussions (ADR 0165), also when an earlier
 * release admitted the request, and what the store exports of them.
 */
class TeamMessagePersonDataIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private TeamMessagePersonDataCatalog catalog;

    @Autowired
    private ApplicationContext beans;

    /** The store of the messages and one beside it: a request that names no store at all does not run. */
    private PersonDataService personData;

    @BeforeEach
    void chooseTheStores() {
        personData =
                TestErasure.of(beans).only("team_message", "mentor_check_in").build();
    }

    @Autowired
    private ObjectMapper mapper;

    @Test
    void shouldEmptyThePersonsMessagesInEveryWorkspaceAndRedactWhatRestsOnThem() {
        long classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        UUID mine = insert(member(1));
        UUID theirs = insert(with(member(2), "author_account_id", classmate));
        UUID answer = Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(composed("ANSWER", 3));
            insertSource(source(id, 0, "MESSAGE", mine));
            return id;
        }));
        Place elsewhere = place();
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirThread = thread(elsewhere, theirTeam, teamReview(elsewhere, theirTeam));
        var abroad = with(with(member(1), "workspace_id", elsewhere.id()), "team_id", theirTeam);
        UUID second = insert(with(abroad, "thread_id", theirThread));

        eraseThroughARequest(author, false);

        for (UUID message : new UUID[] {mine, second}) {
            assertThat(row(message))
                    .containsEntry("author_account_id", null)
                    .containsEntry("body", null)
                    .doesNotContainEntry("redacted_at", null);
        }
        assertThat(row(answer)).containsEntry("body", null);
        assertThat(row(theirs)).containsEntry("body", "We keep it");
    }

    @Test
    void shouldExportOnlyThePersonsOwnMessagesWithTheirWords() {
        long classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        UUID mine = insert(member(1));
        insert(with(member(2), "author_account_id", classmate));
        insert(composed("ANSWER", 3));
        var store = store();

        var records = store.export(store.select(scope(author)), scope(author));

        assertThat(records).singleElement().satisfies(record -> {
            assertThat(record.path("id").asString()).isEqualTo(mine.toString());
            assertThat(record.path("body").asString()).isEqualTo("We keep it");
        });
    }

    @Test
    void shouldEraseAlsoAMessageWrittenAfterThePreviewAndChangeNothingWhenRunAgain() {
        var store = store();
        var frozen = store.select(scope(author));
        UUID late = insert(member(1));

        erase(store, frozen, scope(author));
        var once = row(late);
        long again = erase(store, frozen, scope(author));

        assertThat(once).containsEntry("body", null).containsEntry("author_account_id", null);
        assertThat(again).isZero();
        assertThat(row(late)).isEqualTo(once);
    }

    @Test
    void shouldGiveUpOnAHeldTeamRedactionLockAtTheLockBoundAndEraseOnceItIsFree() throws Exception {
        UUID mine = insert(member(1));
        var store = store();
        var holder = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.query("SELECT public.lock_team_redaction()", rs -> {}));
        var erasing = CompletableFuture.supplyAsync(
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    jdbc.execute("SET LOCAL lock_timeout = '200ms'");
                    return store.erase(store.select(scope(author)), scope(author));
                })),
                Thread::startVirtualThread);

        holder.commitAfter(
                erasing,
                () -> assertThatThrownBy(() -> erasing.get(20, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .rootCause()
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                cause -> assertThat(cause.getSQLState()).isEqualTo("55P03")));

        assertThat(row(mine)).containsEntry("body", "We keep it");
        assertThat(erase(store, store.select(scope(author)), scope(author))).isOne();
        assertThat(row(mine)).containsEntry("body", null);
    }

    @Test
    void shouldSelectAndChangeNothingForAnotherPersonOrAPersonWithoutAnAccount() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID mine = insert(member(1));
        var before = row(mine);
        var store = store();

        for (PersonScope other : new PersonScope[] {scope(classmate), new PersonScope(null, List.of(), List.of())}) {
            var selected = store.select(other);
            assertThat(selected.rows()).isEmpty();
            assertThat(erase(store, selected, other)).isZero();
        }
        assertThat(row(mine)).isEqualTo(before);
    }

    @Test
    void shouldCompleteAnErasureAdmittedBeforeTheStoreWasAdded() {
        UUID mine = insert(member(1));

        UUID request = eraseThroughARequest(author, true);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(row(mine)).containsEntry("body", null).containsEntry("author_account_id", null);
    }

    /** An administrator's erasure of the person, optionally as an earlier release froze it: without this store. */
    private UUID eraseThroughARequest(long subject, boolean admittedByAnEarlierRelease) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var preview = personData.preview(administratorId, subject, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, administratorId, true, false);
        if (admittedByAnEarlierRelease) {
            var selections =
                    mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
            selections.remove("team_message");
            jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", selections.toString(), id);
        }
        ErasureFixtures.run(personData, id);
        return id;
    }

    private PersonDataContributor store() {
        return catalog.contributors().getFirst();
    }

    private long erase(PersonDataContributor store, PersonDataSelection selection, PersonScope scope) {
        return Objects.requireNonNull(transactions.execute(status -> store.erase(selection, scope)));
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }
}
