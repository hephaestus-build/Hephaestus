package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.OrganizationProject;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthDatasource;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@UnboundEntryPoint
@TestPropertySource(properties = "hephaestus.evidence.bucket=false")
@Import(InMemoryEvidenceObjects.class)
class OrganizationErasureIntegrationTest extends RealAuthIntegrationTest {
    @MockitoSpyBean
    private InMemoryEvidenceObjects objects;

    @Autowired
    private OrganizationJobs jobs;

    @Autowired
    private OrganizationErasure erasure;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PrivacyJournalShipping shipping;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private SlackDeliveries deliveries;

    @Test
    void erasesOnlyTheDueOrganizationAfterTheLastSendAndTheLastObjectDeletion() {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = jobs.all().stream().filter(o -> o.first()).findFirst().orElseThrow();
        var survivor = OrganizationProject.create(owner, first.id());
        long target = second(owner);
        var project = OrganizationProject.create(owner, target);
        var before = snapshot(owner, survivor);
        UUID id = UUID.randomUUID();
        objects.put(project.workspace(), id, new byte[] {1});
        objects.put(survivor.workspace(), id, new byte[] {2});
        Mockito.doThrow(new IllegalStateException("Storage unavailable"))
                .doCallRealMethod()
                .when(objects)
                .erase(project.workspace(), id);
        owner.update("""
                INSERT INTO artifact(organization_id,workspace_id,id,request_key,state,object_key,metadata,created_at)
                    VALUES (?,?,?,'pending','pending',decode(repeat('00',65),'hex'),'{}'::jsonb,now())
                """, target, project.workspace(), id);
        owner.update("UPDATE organization SET state='ERASING',erase_after=now() WHERE id=?", target);
        var customer = jobs.require(target);
        Mockito.doReturn(true).doCallRealMethod().when(deliveries).sendingInOrganization();
        assertThat(customer.bind().call(() -> erasure.erase(false))).isFalse();
        assertThat(owner.queryForObject("SELECT status FROM workspace WHERE id=?", String.class, project.workspace()))
                .isEqualTo("ACTIVE");
        assertThatThrownBy(() -> customer.bind().call(() -> erasure.erase(false)))
                .hasMessage("Storage unavailable");
        assertThat(owner.queryForObject("SELECT status FROM workspace WHERE id=?", String.class, project.workspace()))
                .isEqualTo("PURGED");
        assertThat(owner.queryForObject("SELECT status FROM account WHERE id=?", String.class, project.account()))
                .isEqualTo("DELETED");
        assertThat(objects.recover(project.workspace(), id)).isPresent();
        assertThat(customer.bind().call(() -> erasure.erase(false))).isTrue();
        assertThat(objects.recover(project.workspace(), id)).isEmpty();
        assertThat(objects.recover(survivor.workspace(), id)).isPresent();
        assertThat(jobs.all()).containsExactly(first);
        assertThat(snapshot(owner, survivor)).isEqualTo(before);
        assertThat(snapshot(owner, project)).isEmpty();
    }

    @Test
    void restoreReappliesTheReceiptEvenWhenItWasAlreadyInTheBackup() {
        var owner = RealAuthDatasource.ownerJdbc();
        long target = second(owner);
        var project = OrganizationProject.create(owner, target);
        UUID id = UUID.randomUUID();
        owner.update("""
                INSERT INTO privacy_journal(organization_id,entry_id,kind,refs,shipped_at)
                VALUES (?,?,'ORGANIZATION_ERASED',jsonb_build_object('organizationId',?::bigint),now())
                """, target, id, target);
        var recovery = new RecoveryJournal(jdbc, transactions, shipping, mapper, jobs, erasure);
        var receipts = List.of(
                new Replay(id, PrivacyJournalKind.ORGANIZATION_ERASED, Map.of("organizationId", target), null, null));
        var manifest = new RecoveryManifest(Instant.EPOCH, Map.of(), Map.of(target, receipts), Map.of());
        for (int attempt = 0; attempt < 2; attempt++) {
            recovery.replay(manifest, (host, facts) -> {
                assertThat(host.first()).isTrue();
                assertThat(facts).isEmpty();
                return () -> {
                    assertThat(OrganizationJobs.requireCurrent()).isEqualTo(host);
                    assertThat(snapshot(owner, project)).isEmpty();
                };
            });
            assertThat(owner.queryForList(
                            "SELECT organization_id FROM organization_erasure WHERE organization_id=? AND erased_at IS NOT NULL",
                            Long.class,
                            target))
                    .containsExactly(target);
        }
        assertThat(snapshot(owner, project)).isEmpty();
        assertThat(jobs.all()).singleElement().matches(o -> o.first());
    }

    private static long second(JdbcTemplate owner) {
        return Objects.requireNonNull(owner.queryForObject("""
            INSERT INTO organization(host,name) SELECT 'second.example.test',name FROM organization WHERE first_organization
            RETURNING id
            """, Long.class));
    }

    private static List<String> snapshot(JdbcTemplate owner, OrganizationProject project) {
        return owner.query(
                """
                SELECT to_jsonb(a)::text FROM account a WHERE id=?
                UNION ALL SELECT to_jsonb(w)::text FROM workspace w WHERE id=?
                UNION ALL SELECT to_jsonb(s)::text FROM integration_server s WHERE id=?
                UNION ALL SELECT to_jsonb(r)::text FROM github.repository r WHERE id=?
                UNION ALL SELECT to_jsonb(i)::text FROM identity i WHERE account_id=?
                ORDER BY 1
                """,
                (row, index) -> Objects.requireNonNull(row.getString(1)),
                project.account(),
                project.workspace(),
                project.server(),
                project.repository(),
                project.account());
    }
}
