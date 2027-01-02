package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class ArtifactKeysTest {
    @Test
    void repositoryReceivesASealedKeyAndTheRotationPassChangesItOnce() {
        var before = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);
        var both = TestSystemSecrets.systemSecretsWithPrior("r".repeat(32), TestSystemSecrets.DEFAULT_KEY);
        var after = TestSystemSecrets.systemSecrets("r".repeat(32));
        var rows = mock(ArtifactRepository.class);
        var owners = mock(OwnerScope.class);
        var workspaces = mock(Workspaces.class);
        var locks = mock(WorkspaceLocks.class);
        when(workspaces.allIds()).thenReturn(List.of(7L));
        when(locks.holdActive(7)).thenReturn(true);
        var records = new ArtifactRecords(
                rows, before, EvidenceService.JSON, owners, mock(ApplicationEventPublisher.class), locks, List.of());
        var sealed = new AtomicReference<byte[]>();
        when(rows.reserve(eq(7L), any(), any(), any(), any())).thenAnswer(call -> {
            sealed.set(call.getArgument(2));
            return 1;
        });
        var id = UUID.randomUUID();
        var meta = new ArtifactIndex.Metadata(
                "input", "part", EvidenceService.JSON.createObjectNode(), 200, List.of(), List.of("source"), null);
        assertThat(records.begin(7, "request", id, null, meta)).isTrue();
        assertThat(sealed.get()).hasSize(65);
        assertThat(ObjectKey.open(before, 7, id, sealed.get())).isEqualTo(meta.key());
        var row = mock(ArtifactRepository.KeyRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getObjectKey()).thenAnswer(_ -> sealed.get());
        when(rows.lockKeys(7, new UUID(0, 0))).thenReturn(List.of(row));
        when(rows.reseal(eq(7L), eq(id), any())).thenAnswer(call -> {
            sealed.set(call.getArgument(2));
            return 1;
        });
        doAnswer(call -> {
                    call.<Runnable>getArgument(1).run();
                    return null;
                })
                .when(owners)
                .inWorkspaceJob(eq(7L), any());
        var keys = new ArtifactKeys(rows, workspaces, owners);
        assertThat(keys.resealWithActiveKey(both)).isOne();
        assertThat(keys.resealWithActiveKey(both)).isZero();
        verify(rows, times(1)).reseal(eq(7L), eq(id), any());
        assertThat(ObjectKey.open(after, 7, id, sealed.get())).isEqualTo(meta.key());
    }
}
