package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxClaims;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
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
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** A conversation-copy receipt cannot commit while its physical sandbox still has the selected person's data. */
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

    @TempDir
    Path root;

    @Test
    void shouldEraseTheCopiesOfIndexedWorkAndThreadsEvenWithoutMembership() throws Exception {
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
        var claims = new PhysicalClaims(root);
        var owner = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                beans.getBean(AgentRuns.class),
                claims);
        var copies = SandboxOwnerFixtures.revocations(beans, owner);
        var store = conversationCatalog(copies).contributors().getFirst();
        var paths = new ArrayList<Path>();
        for (var workspace : List.of(issues, changes, threads, other)) {
            var sandbox =
                    owner.ensure(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
            paths.add(claims.copy(sandbox.claimName()));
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

        assertThat(paths.get(0)).doesNotExist();
        assertThat(paths.get(1)).doesNotExist();
        assertThat(paths.get(2)).doesNotExist();
        assertThat(paths.get(3)).exists();
    }

    @Test
    void shouldAcknowledgeOnlyAfterPhysicalCopiesAreGoneAndKeepOtherWorkspacesAndReviews() throws Exception {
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
        var claims = new PhysicalClaims(root);
        var owner = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                beans.getBean(AgentRuns.class),
                claims);
        var copy = owner.ensure(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        var other = owner.ensure(
                otherWorkspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        var review = owner.ensure(workspace.getId(), "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        Path copiedPerson = claims.copy(copy.claimName());
        Path otherCopy = claims.copy(other.claimName());
        Path reviewCopy = claims.copy(review.claimName());
        var offline = service(SandboxOwnerFixtures.revocations(beans, null));
        var request = Objects.requireNonNull(
                        transactions.execute(status -> offline.preview(administratorId, personId, List.of())))
                .request();
        transactions.executeWithoutResult(
                status -> offline.requestErasure(request.getId(), administratorId, true, false));

        offline.run(request.getId());

        assertThat(offline.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertNoAcknowledgement(request.getId());
        assertSandbox(copy, "REQUESTED");
        assertThat(copiedPerson).exists();
        assertThat(otherCopy).exists();
        assertThat(reviewCopy).exists();
        var online = service(SandboxOwnerFixtures.revocations(beans, owner));
        claims.failDelete = true;
        transactions.executeWithoutResult(
                status -> online.requestErasure(request.getId(), administratorId, true, false));

        online.run(request.getId());

        assertThat(online.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertNoAcknowledgement(request.getId());
        assertSandbox(copy, "DELETING");
        assertThat(copiedPerson).exists();
        assertThat(otherCopy).exists();
        assertThat(reviewCopy).exists();
        claims.failDelete = false;
        transactions.executeWithoutResult(
                status -> online.requestErasure(request.getId(), administratorId, true, false));

        online.run(request.getId());

        var completed = online.get(request.getId()).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(mapper.readTree(Objects.requireNonNull(completed.getCompletedJson()))
                        .has(ConversationEntryRepository.COPIES_PERSON_DATA_STORE))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        Integer.class,
                        copy.id(),
                        copy.workspaceId()))
                .isZero();
        assertThat(copiedPerson).doesNotExist();
        assertThat(claims.names()).doesNotContain(copy.claimName());
        assertSandbox(other, "REQUESTED");
        assertSandbox(review, "REQUESTED");
        assertThat(otherCopy).exists();
        assertThat(reviewCopy).exists();
    }

    @Test
    void shouldKeepFrozenPhysicalCustodyAfterItsSandboxRowIsPurgedAndRemoveNewerCopiesToo() throws Exception {
        var person = persistUser("purged-conversation-copy-person");
        var workspace =
                createWorkspace("purged-conversation-copy-person", "Copy", "purged-copy-org", AccountType.ORG, person);
        long personId = accountId(person);
        var administrator = new Account("Purged-copy erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var claims = new PhysicalClaims(root);
        var owner = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                beans.getBean(AgentRuns.class),
                claims);
        String subject = "conversation:" + UUID.randomUUID();
        var original = owner.ensure(workspace.getId(), subject, AgentSandboxKind.CONVERSATION);
        Path copiedPerson = claims.copy(original.claimName());
        var online = service(SandboxOwnerFixtures.revocations(beans, owner));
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
        assertThat(copiedPerson).exists();
        assertThat(claims.names()).contains(original.claimName());
        var offline = service(SandboxOwnerFixtures.revocations(beans, null));

        offline.run(request.getId());

        assertThat(offline.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertNoAcknowledgement(request.getId());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE id=? AND workspace_id=?",
                        Integer.class,
                        original.id(),
                        original.workspaceId()))
                .isZero();
        assertThat(copiedPerson).exists();
        assertThat(claims.names()).contains(original.claimName());
        assertThat(Objects.requireNonNull(offline.get(request.getId()).request().getSelectionsJson()))
                .contains(original.id().toString());
        var newer = owner.ensure(workspace.getId(), subject, AgentSandboxKind.CONVERSATION);
        Path newerCopy = claims.copy(newer.claimName());
        assertThat(newer.id()).isNotEqualTo(original.id());
        assertThat(newerCopy).exists();
        transactions.executeWithoutResult(
                status -> online.requestErasure(request.getId(), administratorId, true, false));

        online.run(request.getId());

        var completed = online.get(request.getId()).request();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(mapper.readTree(Objects.requireNonNull(completed.getCompletedJson()))
                        .path(ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
                        .path("count")
                        .asLong())
                .isEqualTo(1);
        assertThat(copiedPerson).doesNotExist();
        assertThat(newerCopy).doesNotExist();
        assertThat(claims.names()).doesNotContain(original.claimName(), newer.claimName());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE workspace_id=? AND id IN (?,?)",
                        Integer.class,
                        workspace.getId(),
                        original.id(),
                        newer.id()))
                .isZero();
    }

    /**
     * A personal space that hosted a turn ends with its owner's erasure, and only after its physical sandbox is gone: a
     * failed claim deletion keeps the space and stops the erasure, and the resumed erasure finishes it (#5094).
     */
    @Test
    void shouldEndAPersonalSpaceOnlyAfterItsPhysicalSandboxIsGone() throws Exception {
        var person = persistUser("personal-space-copy-person");
        long personId = accountId(person);
        long spaceId = PersonalSpaceFixtures.insert(jdbc, personId);
        // A source check can have no event. The account purge must still remove it with its item.
        assertThat(PostgreSQLTestContainer.ownerJdbc().update("""
                WITH work AS (INSERT INTO item(workspace_id,kind,source_id) VALUES (?,'scm.repository',42)
                    RETURNING id,workspace_id)
                INSERT INTO review_occasion(id,workspace_id,item_id,state,decided_at,wake_id,wake_at)
                SELECT gen_random_uuid(),workspace_id,id,'OBSERVED',now(),gen_random_uuid(),now() FROM work
                """, spaceId)).isOne();
        UUID conversation = PersonalSpaceFixtures.insertFinishedTurn(jdbc, spaceId, personId);
        var otherPerson = persistUser("personal-space-copy-other");
        var otherWorkspace =
                createWorkspace("personal-space-copy-other", "Other", "space-copy-other", AccountType.ORG, otherPerson);
        var administrator = new Account("Personal-space erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var claims = new PhysicalClaims(root);
        var owner = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                beans.getBean(AgentRuns.class),
                claims);
        var copy = owner.ensure(spaceId, "conversation:" + conversation, AgentSandboxKind.CONVERSATION);
        var other = owner.ensure(
                otherWorkspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        Path copiedPerson = claims.copy(copy.claimName());
        Path otherCopy = claims.copy(other.claimName());
        // Every store of the server, so the account step's own teardown of the space runs too.
        var service = productionService(SandboxOwnerFixtures.revocations(beans, owner));
        var request = Objects.requireNonNull(
                        transactions.execute(status -> service.preview(administratorId, personId, List.of())))
                .request();
        claims.failDelete = true;
        transactions.executeWithoutResult(
                status -> service.requestErasure(request.getId(), administratorId, true, false));

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertNoAcknowledgement(request.getId());
        assertSandbox(copy, "DELETING");
        assertThat(copiedPerson).exists();
        assertThat(jdbc.queryForObject("SELECT status FROM workspace WHERE id=?", String.class, spaceId))
                .as("the space is closed to requests and run claims, and kept")
                .isEqualTo("SUSPENDED");
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, personId))
                .isEqualTo("DELETING");
        claims.failDelete = false;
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
        assertThat(copiedPerson).doesNotExist();
        assertThat(claims.names()).doesNotContain(copy.claimName());
        for (String table : List.of("workspace", "agent_sandbox", "conversation", "agent_run"))
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM " + table + " WHERE "
                                    + (table.equals("workspace") ? "id" : "workspace_id") + "=?",
                            Integer.class,
                            spaceId))
                    .as(table)
                    .isZero();
        assertSandbox(other, "REQUESTED");
        assertThat(otherCopy).exists();
    }

    /**
     * A resumed erasure deletes every physical sandbox of the personal space, also when its frozen copy selection does
     * not name the space, as a selection frozen before the space was selected there does not. The first attempt is
     * interrupted after the suspension, before the sandbox is gone; the resumed one leaves no sandbox of the space.
     */
    @Test
    void shouldDeleteThePersonalSpacesSandboxOnResumeWhenTheFrozenSelectionLacksTheSpace() throws Exception {
        var person = persistUser("personal-space-resume-person");
        long personId = accountId(person);
        long spaceId = PersonalSpaceFixtures.insert(jdbc, personId);
        UUID conversation = PersonalSpaceFixtures.insertFinishedTurn(jdbc, spaceId, personId);
        var administrator = new Account("Personal-space resume administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(
                accountRepository.saveAndFlush(administrator).getId());
        var claims = new PhysicalClaims(root);
        var owner = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                beans.getBean(AgentRuns.class),
                claims);
        var copy = owner.ensure(spaceId, "conversation:" + conversation, AgentSandboxKind.CONVERSATION);
        Path copiedPerson = claims.copy(copy.claimName());
        var service = productionService(SandboxOwnerFixtures.revocations(beans, owner));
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
        claims.failDelete = true;

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(jdbc.queryForObject("SELECT status FROM workspace WHERE id=?", String.class, spaceId))
                .isEqualTo("SUSPENDED");
        assertThat(copiedPerson).exists();
        claims.failDelete = false;
        transactions.executeWithoutResult(
                status -> service.requestErasure(request.getId(), administratorId, true, false));

        service.run(request.getId());

        assertThat(service.get(request.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE workspace_id=?", Integer.class, spaceId))
                .isZero();
        assertThat(copiedPerson).doesNotExist();
        assertThat(claims.names()).doesNotContain(copy.claimName());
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
        var claims = new PhysicalClaims(root);
        var owner = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                beans.getBean(AgentRuns.class),
                claims);
        var copy = owner.ensure(workspace.getId(), "conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        Path copiedPerson = claims.copy(copy.claimName());
        var online = service(SandboxOwnerFixtures.revocations(beans, owner));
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
        assertThat(copiedPerson).exists();
    }

    private void assertSandbox(AgentSandboxes.LiveSandbox sandbox, String state) {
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

    /** The server's person-data service, with the store of copied tool results on the given physical copy owner. */
    private PersonDataService productionService(ConversationSandboxCopies copies) {
        var catalogs = new ArrayList<PersonDataCatalog>(
                beans.getBeansOfType(PersonDataCatalog.class).values());
        catalogs.removeIf(ConversationToolResultCopyPersonDataCatalog.class::isInstance);
        catalogs.add(conversationCatalog(copies));
        return new PersonDataService(
                beans.getBean(PersonDataScopeResolver.class),
                new PersonDataRegistry(catalogs),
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
                        beans.getBean(PersonIdentityResolver.class), List.of(), new OwnerScope(jdbc)),
                new PersonDataRegistry(List.of(new ToolCopyStore(List.of(store)))),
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

    @PersonDataStores(ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
    private record ToolCopyStore(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    private static final class PhysicalClaims implements SandboxClaims {
        private final Path root;
        private boolean failDelete;

        private PhysicalClaims(Path root) {
            this.root = root;
        }

        Path copy(String name) {
            return root.resolve(name);
        }

        @Override
        public void create(Claim claim) {
            try {
                Files.writeString(copy(claim.name()), "person data in the sandbox");
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public void delete(String name) {
            if (failDelete) throw new IllegalStateException("Physical sandbox deletion failed");
            try {
                Files.deleteIfExists(copy(name));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public List<ListedClaim> list() {
            return names().stream().map(name -> new ListedClaim(name, false)).toList();
        }

        List<String> names() {
            try (var files = Files.list(root)) {
                return files.map(file -> file.getFileName().toString()).toList();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public Optional<PodEnd> podEnd(String name) {
            return Optional.empty();
        }
    }
}
