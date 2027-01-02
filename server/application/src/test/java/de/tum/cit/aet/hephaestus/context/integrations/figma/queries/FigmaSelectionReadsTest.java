package de.tum.cit.aet.hephaestus.context.integrations.figma.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.principal.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedWorkRepository;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturingMembers;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter.FigmaSelectionIndexer;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@Tag("unit")
class FigmaSelectionReadsTest {
    private final CapturingMembers members = mock();
    private final CapturedWorkRepository captures = mock();
    private final FigmaSelectionReads reads = new FigmaSelectionReads(members, captures, new FigmaSelectionIndexer());
    private final UUID key = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    private static PersonAct session(InstalledClientKind kind, long workspace) {
        AccountPrincipal principal = mock();
        when(principal.sessionId()).thenReturn(UUID.randomUUID());
        when(principal.accountId()).thenReturn(9L);
        when(principal.verifiedWorkspaceId()).thenReturn(workspace);
        when(principal.clientKind()).thenReturn(kind);
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        return PersonAct.fromPrincipal();
    }

    @Test
    void shouldWithholdTheSelectionOutsideTheVerifiedHostSession() {
        var other = session(InstalledClientKind.BROWSER_EXTENSION, 1);
        assertThat(reads.read(other, 1, key, version)).isEmpty();
        var host = session(InstalledClientKind.FIGMA_PLUGIN, 1);
        assertThat(reads.read(host, 2, key, version)).isEmpty();
        session(InstalledClientKind.FIGMA_PLUGIN, 1);
        assertThat(reads.read(host, 1, key, version)).isEmpty();
        clearPrincipal();
        assertThat(reads.read(host, 1, key, version)).isEmpty();
        verifyNoInteractions(members, captures);
    }

    @Test
    void shouldReadOnlyTheSendersMatchingLiveSubmission() throws IOException {
        var host = session(InstalledClientKind.FIGMA_PLUGIN, 1);
        when(members.require(host, 1)).thenReturn(9L);
        var expires = Instant.EPOCH.plusSeconds(60);
        var row = new CapturedWorkRepository.StoredCapture(
                version,
                3,
                ItemKind.CAPTURED_BOARD,
                key,
                7,
                null,
                "digest",
                "PART_OF_PAGE",
                Instant.EPOCH,
                expires,
                true);
        when(captures.findAvailable(1, 9, version)).thenReturn(Optional.of(row));
        CapturedWorkRepository.Document doc = mock();
        when(doc.getNormalizerId()).thenReturn("figma-selection");
        when(doc.getNormalizerVersion()).thenReturn(1);
        when(doc.getContent()).thenReturn(new ClassPathResource("board-review/figma-v1.json").getContentAsByteArray());
        when(captures.findDocument(1, 9, version)).thenReturn(Optional.of(doc)).thenReturn(Optional.empty());
        assertThat(reads.read(host, 1, UUID.randomUUID(), version)).isEmpty();
        assertThat(reads.read(host, 1, key, UUID.randomUUID())).isEmpty();
        var selection = reads.read(host, 1, key, version).orElseThrow();
        assertThat(selection.version()).isEqualTo(version);
        assertThat(selection.sequence()).isEqualTo(7);
        assertThat(selection.extent()).isEqualTo(CapturedExtent.PART_OF_PAGE);
        assertThat(selection.expiresAt()).isEqualTo(expires);
        assertThat(selection.submitted().board().elements()).isNotEmpty();
        assertThat(reads.read(host, 1, key, version)).isEmpty();
    }
}
