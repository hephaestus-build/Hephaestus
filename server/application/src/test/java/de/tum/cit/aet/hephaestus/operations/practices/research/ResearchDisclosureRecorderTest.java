package de.tum.cit.aet.hephaestus.operations.practices.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.ResearchParticipationQuery.ResearchQuestion;
import de.tum.cit.aet.hephaestus.core.auth.spi.ResearchDisclosureAudit;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ResearchDisclosureRecorderTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    /** ADR 0125 decision 14: the audit names the configured minimum, neither the default nor the participant count. */
    @Test
    void shouldAuditTheConfiguredMinimumWhenItIsNotTheDefault() {
        var disclosures = mock(ResearchDisclosureRepository.class);
        var consent = mock(ResearchParticipationQuery.class);
        var audit = mock(ResearchDisclosureAudit.class);
        var recorder = new ResearchDisclosureRecorder(
                disclosures,
                mock(ResearchDisclosureSubjectRepository.class),
                consent,
                audit,
                mock(PrivacyJournal.class),
                new ResearchProperties(2));
        var question = new ResearchQuestion("2026-10-04", "AET");
        Map<Long, Long> grants = Map.of(1L, 101L, 2L, 102L, 3L, 103L);
        when(consent.currentQuestion()).thenReturn(Optional.of(question));
        when(consent.lockCurrentGrants(any())).thenReturn(grants);
        when(disclosures.save(any())).thenAnswer(call -> call.getArgument(0));
        when(audit.recordRelease(anyLong(), anyLong(), any(), anyInt(), anyInt()))
                .thenReturn(true);
        UUID dataset = UUID.randomUUID();

        var released = recorder.authorize(
                new ResearchDisclosureRecorder.Release(
                        dataset,
                        41L,
                        NOW.minusSeconds(86_400),
                        NOW,
                        NOW.plusSeconds(86_400),
                        "a".repeat(64),
                        new ResearchDatasetAssembler.ReceiptCounts(3, 3, 0, 0, 0)),
                snapshot(question, grants),
                Map.of(1L, "p_a", 2L, "p_b", 3L, "p_c"),
                9L,
                NOW);

        assertThat(released.getId()).isEqualTo(dataset);
        verify(audit).recordRelease(9L, 41L, dataset, ResearchDataset.VERSION, 2);
    }

    private static ResearchSnapshot snapshot(ResearchQuestion question, Map<Long, Long> grants) {
        return new ResearchSnapshot(
                41L, NOW, question, grants, List.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
