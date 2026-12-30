package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationToolResultCopyPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.PersonChannelWorkspaces;
import de.tum.cit.aet.hephaestus.reviews.spi.StoredResults;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** A conversation-copy receipt cannot commit while a sandbox row of the selected person's workspace remains. */
class ConversationSandboxErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldEraseTheCopiesOfIndexedWorkAndThreadsEvenWithoutMembership() {
        var admin = persistUser("copy-custodian");
        var issues = createWorkspace("copy-issues", "Issues", "copy-issues", AccountType.ORG, admin);
        var changes = createWorkspace("copy-changes", "Changes", "copy-changes", AccountType.ORG, admin);
        var threads = createWorkspace("copy-threads", "Threads", "copy-threads", AccountType.ORG, admin);
        var other = createWorkspace("copy-other-kind", "Other", "copy-other-kind", AccountType.ORG, admin);
        jdbc.update("""
            INSERT INTO item(workspace_id,kind,source_id,removed_at) VALUES
              (?,'scm.issue',818001,now()), (?,'scm.pull_request',818002,NULL), (?,'scm.repository',818001,NULL)
            """, issues.getId(), changes.getId(), other.getId());
        var thread = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO slack_thread(workspace_id,slack_channel_id,slack_thread_ts)
            VALUES (?,'C-COPY','1700000000.000001') RETURNING id
            """, Long.class, threads.getId()));
        var person = new PersonScope(null, List.of(), List.of(), List.of(thread), List.of(), List.of(818001L, 818002L));
        var copies = beans.getBean(ConversationSandboxCopies.class);
        var store = conversationCatalog(copies).contributors().getFirst();
        var rows = new ArrayList<Sandbox>();
        for (var workspace : List.of(issues, changes, threads, other)) {
            rows.add(sandbox(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION));
        }
        var selection = store.select(person);
        assertThat(selection.rows())
                .allSatisfy(row -> assertThat(row.columns()).containsEntry("broad", "true"))
                .extracting(row -> row.columns().get("workspace_id"))
                .containsExactly(
                        issues.getId().toString(),
                        changes.getId().toString(),
                        threads.getId().toString());
        var outline = mock(OutlinePersonCopyScope.class);
        when(outline.onlyOutline(person)).thenReturn(true);
        when(outline.selectSources(person)).thenReturn(new OutlinePersonCopyScope.Selection(Map.of(), true));
        assertThat(conversationCatalog(copies, Optional.of(outline))
                        .contributors()
                        .getFirst()
                        .select(person)
                        .rows())
                .isEmpty();

        store.prepareErasure(selection, person);

        for (var gone : rows.subList(0, 3)) assertGone(gone);
        assertSandbox(rows.get(3), "REQUESTED");
    }

    @Test
    void shouldEraseTheRowsOfAnEarlierReleaseAndKeepOtherWorkspacesAndReviews() {
        var person = persistUser("conversation-copy-person");
        var workspace = createWorkspace("conversation-copy-person", "Copy", "copy-org", AccountType.ORG, person);
        var otherPerson = persistUser("conversation-copy-other");
        var otherWorkspace =
                createWorkspace("conversation-copy-other", "Other", "copy-other", AccountType.ORG, otherPerson);
        long personId = accountId(person);
        var administrator = new Account("Erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var copy = sandbox(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        var other = sandbox(
                otherWorkspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        var review = sandbox(workspace.getId(), "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var online = service(beans.getBean(ConversationSandboxCopies.class));
        var request = Objects.requireNonNull(
                        transactions.execute(status -> online.preview(administratorId, personId, List.of())))
                .request();
        transactions.executeWithoutResult(
                status -> online.requestErasure(request.getId(), administratorId, true, false));

        online.run(request.getId());

        var completed = online.get(request.getId()).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(mapper.readTree(Objects.requireNonNull(completed.getCompletedJson()))
                        .has(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .isTrue();
        assertGone(copy);
        assertSandbox(other, "REQUESTED");
        assertSandbox(review, "REQUESTED");
    }

    @Test
    void shouldEraseANewerCopyWhenTheFrozenRowIsAlreadyGone() {
        var person = persistUser("purged-conversation-copy-person");
        var workspace =
                createWorkspace("purged-conversation-copy-person", "Copy", "purged-copy-org", AccountType.ORG, person);
        long personId = accountId(person);
        var administrator = new Account("Purged-copy erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        String subject = "conversation:" + UUID.randomUUID();
        var original = sandbox(workspace.getId(), subject, AgentSandboxKind.CONVERSATION);
        var online = service(beans.getBean(ConversationSandboxCopies.class));
        var request = Objects.requireNonNull(
                        transactions.execute(status -> online.preview(administratorId, personId, List.of())))
                .request();
        assertThat(Objects.requireNonNull(request.getSelectionsJson()))
                .contains("sandbox_ids", original.id().toString());
        assertThat(mapper.readTree(Objects.requireNonNull(request.getCountsJson()))
                        .path(ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
                        .asLong())
                .isEqualTo(1);
        transactions.executeWithoutResult(
                status -> online.requestErasure(request.getId(), administratorId, true, false));
        jdbc.update("DELETE FROM agent_sandbox WHERE id=? AND workspace_id=?", original.id(), original.workspaceId());
        var newer = sandbox(workspace.getId(), subject, AgentSandboxKind.CONVERSATION);

        online.run(request.getId());

        var completed = online.get(request.getId()).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(mapper.readTree(Objects.requireNonNull(completed.getCompletedJson()))
                        .path(ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
                        .path("count")
                        .asLong())
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE workspace_id=? AND id IN (?,?)",
                        Integer.class,
                        workspace.getId(),
                        original.id(),
                        newer.id()))
                .isZero();
    }

    /**
     * A personal space that hosted a turn ends with its owner's erasure, and only after its sandbox row is gone: a
     * failed deletion keeps the space and stops the erasure, and the resumed erasure finishes it (#5094).
     */
    @Test
    void shouldEndAPersonalSpaceOnlyAfterItsSandboxRowIsGone() {
        var person = persistUser("personal-space-copy-person");
        long personId = accountId(person);
        long spaceId = PersonalSpaceFixtures.insert(jdbc, personId);
        UUID conversation = PersonalSpaceFixtures.insertFinishedTurn(jdbc, spaceId, personId);
        var otherPerson = persistUser("personal-space-copy-other");
        var otherWorkspace =
                createWorkspace("personal-space-copy-other", "Other", "space-copy-other", AccountType.ORG, otherPerson);
        var administrator = new Account("Personal-space erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var copy = sandbox(spaceId, "conversation:" + conversation, AgentSandboxKind.CONVERSATION);
        var other = sandbox(
                otherWorkspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        // Every store of the server, so the account step's own teardown of the space runs too.
        var copies = new FailingCopies(beans.getBean(ConversationSandboxCopies.class));
        var service = productionService(copies);
        var request = Objects.requireNonNull(
                        transactions.execute(status -> service.preview(administratorId, personId, List.of())))
                .request();
        copies.fail = true;
        transactions.executeWithoutResult(
                status -> service.requestErasure(request.getId(), administratorId, true, false));

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertNoAcknowledgement(request.getId());
        assertSandbox(copy, "REQUESTED");
        assertThat(jdbc.queryForObject("SELECT status FROM workspace WHERE id=?", String.class, spaceId))
                .as("the space is closed to requests and run claims, and kept")
                .isEqualTo("SUSPENDED");
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, personId))
                .isEqualTo("DELETING");
        copies.fail = false;
        transactions.executeWithoutResult(
                status -> service.requestErasure(request.getId(), administratorId, true, false));

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, personId))
                .isEqualTo("DELETED");
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM review_occasion WHERE workspace_id=?", Long.class, spaceId))
                .isZero();
        for (String table : List.of("workspace", "agent_sandbox", "conversation", "agent_run"))
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM " + table + " WHERE "
                                    + (table.equals("workspace") ? "id" : "workspace_id") + "=?",
                            Integer.class,
                            spaceId))
                    .as(table)
                    .isZero();
        assertSandbox(other, "REQUESTED");
    }

    /**
     * A resumed erasure deletes every sandbox row of the personal space, also when its frozen copy selection does
     * not name the space, as a selection frozen before the space was selected there does not. The first attempt is
     * interrupted after the suspension, before the sandbox is gone; the resumed one leaves no sandbox of the space.
     */
    @Test
    void shouldDeleteThePersonalSpacesSandboxOnResumeWhenTheFrozenSelectionLacksTheSpace() {
        var person = persistUser("personal-space-resume-person");
        long personId = accountId(person);
        long spaceId = PersonalSpaceFixtures.insert(jdbc, personId);
        UUID conversation = PersonalSpaceFixtures.insertFinishedTurn(jdbc, spaceId, personId);
        var administrator = new Account("Personal-space resume administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var copy = sandbox(spaceId, "conversation:" + conversation, AgentSandboxKind.CONVERSATION);
        var copies = new FailingCopies(beans.getBean(ConversationSandboxCopies.class));
        var service = productionService(copies);
        var request = Objects.requireNonNull(
                        transactions.execute(status -> service.preview(administratorId, personId, List.of())))
                .request();
        transactions.executeWithoutResult(
                status -> service.requestErasure(request.getId(), administratorId, true, false));
        jdbc.update(
                """
                UPDATE person_data_request SET selections_json = jsonb_set(selections_json::jsonb, ?::text[],
                    (SELECT coalesce(jsonb_agg(row_key), '[]'::jsonb)
                       FROM jsonb_array_elements(selections_json::jsonb #> ?::text[]) row_key
                      WHERE row_key #>> '{columns,workspace_id}' <> ?))::text
                WHERE id = ?
                """,
                "{" + ConversationEntryRepository.COPIES_PERSON_DATA_STORE + ",rows}",
                "{" + ConversationEntryRepository.COPIES_PERSON_DATA_STORE + ",rows}",
                Long.toString(spaceId),
                request.getId());
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT selections_json FROM person_data_request WHERE id=?", String.class, request.getId())))
                .doesNotContain(copy.id().toString());
        ErasureFixtures.pastTheOpenWrites(jdbc, request.getId());
        copies.fail = true;

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(jdbc.queryForObject("SELECT status FROM workspace WHERE id=?", String.class, spaceId))
                .isEqualTo("SUSPENDED");
        copies.fail = false;
        transactions.executeWithoutResult(
                status -> service.requestErasure(request.getId(), administratorId, true, false));

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE workspace_id=?", Integer.class, spaceId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id=?", Integer.class, spaceId))
                .isZero();
    }

    /** A stored workspace key without its frozen sandboxes is invalid: the erasure stops instead of skipping a copy. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "selections_json::jsonb #- '{%s,rows,0,columns,sandbox_ids}'",
                "jsonb_set(selections_json::jsonb, '{%s,rows,0,columns,sandbox_ids}', 'null')"
            })
    void shouldStopTheErasureWhenAStoredWorkspaceKeyLacksItsSandboxes(String withoutSandboxes) {
        String slug = "sandboxless-copy-" + System.nanoTime();
        var person = persistUser(slug);
        var workspace = createWorkspace(slug, "Copy", "sandboxless-copy-org", AccountType.ORG, person);
        long personId = accountId(person);
        var administrator = new Account("Sandboxless erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var copy = sandbox(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        var online = service(beans.getBean(ConversationSandboxCopies.class));
        var request = Objects.requireNonNull(
                        transactions.execute(status -> online.preview(administratorId, personId, List.of())))
                .request();
        transactions.executeWithoutResult(
                status -> online.requestErasure(request.getId(), administratorId, true, false));
        jdbc.update(
                "UPDATE person_data_request SET selections_json=(%s)::text WHERE id=?"
                        .formatted(withoutSandboxes.formatted(ConversationEntryRepository.COPIES_PERSON_DATA_STORE)),
                request.getId());
        ErasureFixtures.pastTheOpenWrites(jdbc, request.getId());

        online.run(request.getId());

        assertThat(jdbc.queryForMap("SELECT state,failure_code FROM person_data_request WHERE id=?", request.getId()))
                .containsEntry("state", "FAILED")
                .containsEntry("failure_code", "STORE_ERASURE_FAILED");
        assertNoAcknowledgement(request.getId());
        assertSandbox(copy, "REQUESTED");
    }

    private record Sandbox(UUID id, long workspaceId) {}

    private Sandbox sandbox(long workspaceId, String subject, AgentSandboxKind kind) {
        var id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO agent_sandbox (id, workspace_id, subject_key, kind, claim_name, shutdown_at, state, created_at, last_used_at)
                VALUES (?, ?, ?, ?, ?, now() + interval '1 hour', 'REQUESTED', now(), now())
                """,
                id,
                workspaceId,
                subject,
                kind.name(),
                "agent-" + id);
        return new Sandbox(id, workspaceId);
    }

    private void assertGone(Sandbox sandbox) {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        Integer.class,
                        sandbox.id(),
                        sandbox.workspaceId()))
                .isZero();
    }

    private void assertSandbox(Sandbox sandbox, String state) {
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        String.class,
                        sandbox.id(),
                        sandbox.workspaceId()))
                .isEqualTo(state);
    }

    private void assertNoAcknowledgement(UUID requestId) {
        String completed = jdbc.queryForObject(
                "SELECT completed_json FROM person_data_request WHERE id=?", String.class, requestId);
        assertThat(mapper.readTree(Objects.requireNonNull(completed))
                        .has(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .isFalse();
    }

    /** The server's person-data service, with the store of copied tool results on the given copy owner. */
    private PersonDataService productionService(ConversationSandboxCopies copies) {
        var copied = conversationCatalog(copies).contributors();
        var owners = beans.getBeansOfType(DataOwner.class).values().stream()
                .map(owner -> owner.owner() == DataOwner.Owner.MENTOR ? TestDataOwner.replacing(owner, copied) : owner)
                .toList();
        return new PersonDataService(
                beans.getBean(PersonDataScopeResolver.class),
                new PersonDataRegistry(owners),
                beans.getBean(PersonDataRequestRepository.class),
                beans.getBean(PersonDataErasureHold.class),
                beans.getBean(AccountDeletion.class),
                beans.getBean(PlatformTransactionManager.class),
                mapper,
                jdbc,
                beans.getBean(MeterRegistry.class),
                beans.getBean(PrivacyJournal.class),
                beans.getBean(PrivacyJournalShipping.class),
                replyDeletions);
    }

    private ConversationToolResultCopyPersonDataCatalog conversationCatalog(ConversationSandboxCopies copies) {
        return conversationCatalog(copies, Optional.empty());
    }

    private ConversationToolResultCopyPersonDataCatalog conversationCatalog(
            ConversationSandboxCopies copies, Optional<OutlinePersonCopyScope> outline) {
        return new ConversationToolResultCopyPersonDataCatalog(
                beans.getBean(NamedParameterJdbcTemplate.class),
                mapper,
                beans.getBean(ConversationRedaction.class),
                beans.getBean(ConversationContextChanges.class),
                beans.getBean(ConversationContextFence.class),
                copies,
                beans.getBean(WorkspaceMemberships.class),
                mock(PersonChannelWorkspaces.class),
                outline,
                beans.getBean(ConversationBasis.class),
                beans.getBean(RecordedScmWork.class),
                beans.getBean(StoredResults.class));
    }

    private PersonDataService service(ConversationSandboxCopies copies) {
        var catalog = conversationCatalog(copies);
        var store = catalog.contributors().stream()
                .filter(contributor -> contributor.store().equals(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .findFirst()
                .orElseThrow();
        return new PersonDataService(
                new PersonDataScopeResolver(
                        beans.getBean(PersonIdentityResolver.class), TestDataOwner.registry(), new OwnerScope(jdbc)),
                TestDataOwner.registry(store),
                beans.getBean(PersonDataRequestRepository.class),
                new PersonDataErasureHold(
                        beans.getBean(IdentityRestrictionService.class),
                        beans.getBean(PersonRemovals.class),
                        beans.getBean(PersonDataCopyFence.class),
                        beans.getBean(AdministratorWorkspaceHold.class)),
                beans.getBean(AccountDeletion.class),
                beans.getBean(PlatformTransactionManager.class),
                mapper,
                jdbc,
                beans.getBean(MeterRegistry.class),
                mock(PrivacyJournal.class),
                mock(PrivacyJournalShipping.class),
                replyDeletions);
    }

    /** Stops an erasure between the suspension of a space and the deletion of its rows. */
    private static final class FailingCopies implements ConversationSandboxCopies {
        private final ConversationSandboxCopies copies;
        private boolean fail;

        private FailingCopies(ConversationSandboxCopies copies) {
            this.copies = copies;
        }

        @Override
        public Map<Long, Set<UUID>> snapshot(Set<Long> workspaceIds) {
            return copies.snapshot(workspaceIds);
        }

        @Override
        public void erase(Map<Long, Set<UUID>> frozenCopies) {
            if (fail) throw new IllegalStateException("The rows cannot be deleted");
            copies.erase(frozenCopies);
        }
    }
}
