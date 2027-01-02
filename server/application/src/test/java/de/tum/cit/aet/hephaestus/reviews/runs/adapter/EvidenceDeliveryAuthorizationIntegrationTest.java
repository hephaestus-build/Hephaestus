package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

class EvidenceDeliveryAuthorizationIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    CheckAdmission admission;

    @Autowired
    CheckRepository checks;

    @Autowired
    EvidenceDeliveryAuthorization authorization;

    @MockitoBean
    CitedSourceAccess access;

    @Autowired
    CheckEvidenceQuery evidence;

    @Autowired
    ItemDescriptorRegistry descriptors;

    @Autowired
    WorkDeclarations declarations;

    /** Refuse only the named use. */
    private EvidenceDeliveryAuthorization refusing(SourceKind source, SourceUsePurpose purpose) {
        var restricted = Mockito.spy(descriptors);
        Mockito.doReturn(false).when(restricted).isSourceUsePermitted(source, purpose);
        return new EvidenceDeliveryAuthorization(restricted, declarations, access, evidence);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Transactional("fixtureTransactionManager")
    void shouldAuthorizeStoredProblemProofWithOrWithoutCheckCitations(boolean ownCitations) {
        var scenario = data.scenario();
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        var candidate = admissions.candidate(pending, CheckOutcome.NOT_MET);
        var check = admit(
                pending,
                new CheckCandidate(
                        candidate.practiceId(),
                        candidate.practiceVersionId(),
                        candidate.itemId(),
                        candidate.revision(),
                        candidate.about(),
                        candidate.outcome(),
                        candidate.summary(),
                        candidate.explanation(),
                        new CheckEvidence(
                                ownCitations ? candidate.evidence().citations() : List.of(), null, null, List.of()),
                        candidate.example(),
                        candidate.facts(),
                        candidate.problems()));
        var stored = checks.findByIdAndWorkspaceId(check.getId(), check.getWorkspaceId())
                .orElseThrow();
        when(access.permitsAll(eq(stored.getWorkspaceId()), eq(List.of(stored.facts())), any()))
                .thenReturn(Set.of(stored.getId()));

        for (var purpose : SourceUsePurpose.values())
            assertThat(authorization.permitsForNewDelivery(stored.getWorkspaceId(), List.of(stored), purpose))
                    .containsExactly(stored.getId());
    }

    /**
     * A Does not apply that a practice's path check proved cites nothing: it rests on the source that the check read.
     * Its words are shown while that source may be used, and withheld only when the source check really refuses it.
     */
    @Test
    @Transactional("fixtureTransactionManager")
    void shouldShowAPathCheckDoesNotApplyThatCitesNothingUnlessItsCheckedSourceIsRefused() {
        var scenario = data.scenario();
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        var candidate = admissions.candidate(pending, CheckOutcome.NOT_MET);
        var source = new SourceKind("scm.pull-request.diff");
        // The candidate that the host seals when no Applies when condition matched the changed paths.
        var check = admit(
                pending,
                new CheckCandidate(
                        candidate.practiceId(),
                        candidate.practiceVersionId(),
                        candidate.itemId(),
                        candidate.revision(),
                        candidate.about(),
                        CheckOutcome.DOES_NOT_APPLY,
                        "This practice does not apply",
                        "No changed path is under docs/.",
                        new CheckEvidence(
                                List.of(),
                                null,
                                new InapplicabilityWarrant(
                                        List.of(source),
                                        "At least one Applies when condition must match",
                                        "No changed path is under docs/.",
                                        null),
                                List.of()),
                        null,
                        WorkflowFacts.empty(),
                        List.of()));
        var stored = checks.findByIdAndWorkspaceId(check.getId(), check.getWorkspaceId())
                .orElseThrow();
        when(access.permitsAll(eq(stored.getWorkspaceId()), anyCollection(), any()))
                .thenReturn(Set.of(stored.getId()));
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;

        assertThat(evidence.citations(stored.getWorkspaceId(), List.of(stored)))
                .containsEntry(stored.getId(), List.of());
        assertThat(authorization.permitsAll(stored.getWorkspaceId(), List.of(stored.facts()), purpose))
                .containsExactly(stored.getId());

        assertThat(refusing(source, purpose).permitsAll(stored.getWorkspaceId(), List.of(stored.facts()), purpose))
                .isEmpty();
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldCheckAnUnquotedSourceAsWellAsTheCitedOneAtDelivery() {
        var scenario = data.scenario();
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        var opened = new SourceKind("scm.pull-request.core");
        var check = admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET), opened);
        var stored = checks.findByIdAndWorkspaceId(check.getId(), check.getWorkspaceId())
                .orElseThrow();
        when(access.permitsAll(eq(stored.getWorkspaceId()), anyCollection(), any()))
                .thenReturn(Set.of(stored.getId()));
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var source = new SourceKind("scm.pull-request.diff");

        assertThat(authorization.permitsAll(stored.getWorkspaceId(), List.of(stored.facts()), purpose))
                .containsExactly(stored.getId());
        assertThat(refusing(opened, purpose).permitsAll(stored.getWorkspaceId(), List.of(stored.facts()), purpose))
                .isEmpty();
        assertThat(refusing(source, purpose).permitsAll(stored.getWorkspaceId(), List.of(stored.facts()), purpose))
                .isEmpty();
    }

    private ReviewCheck admit(ReviewAdmissionData.Pending pending, CheckCandidate candidate, SourceKind... opened) {
        return admission
                .admit(
                        pending.review().getWorkspaceId(),
                        pending.review(),
                        new CheckAdmission.Closed(
                                candidate,
                                null,
                                null,
                                null,
                                null,
                                null,
                                CapturedTextProbe.NONE,
                                new PinnedEvidence.Reads(Set.of(), Set.of(opened))),
                        Instant.now())
                .check();
    }
}
