package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckEvidenceQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.admission.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import tools.jackson.databind.json.JsonMapper;

class EvidenceDeliveryAuthorizationTest extends BaseUnitTest {
    @Test
    void keepsVerifiedDeliveryIndependentOfRuntimeJobRetention() {
        var sources = mock(ItemDescriptorRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, selected(), access, evidence(quotes));
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .aboutAccountId(2L)
                .aboutRole("AUTHOR")
                .recordedSourceKinds(new String[] {"docs.document.core"})
                .build();
        stubQuotes(
                quotes, check.getId(), row(check.getId(), null, AdmittedResultFixtures.citation("docs.document.core")));
        when(access.permitsAll(1, List.of(check.facts()), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Set.of(check.getId()));
        when(sources.isSourceUsePermitted(any(), eq(SourceUsePurpose.CONVERSATIONAL_MENTORING)))
                .thenReturn(true);
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .containsExactly(check.getId());
        when(access.permitsAll(1, List.of(check.facts()), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Set.of());
        assertThat(authorization.permits(1, check, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThat(authorization.permits(9, check, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldAuthorizeProblemOnlyProofWhenEveryCitationAndLiveAccessPermitUse(SourceUsePurpose purpose) {
        var sources = mock(ItemDescriptorRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, selected(), access, evidence(quotes));
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .aboutAccountId(2L)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"scm.pull-request.core"})
                .build();
        stubQuotes(
                quotes,
                check.getId(),
                row(check.getId(), UUID.randomUUID(), AdmittedResultFixtures.citation("scm.pull-request.core")));
        when(access.permitsAll(1, List.of(check.facts()), purpose)).thenReturn(Set.of(check.getId()));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .containsExactly(check.getId());
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(false);
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .isEmpty();
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .containsExactly(check.getId());
        when(access.permitsAll(1, List.of(check.facts()), purpose)).thenReturn(Set.of());
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .isEmpty();
    }

    /**
     * What a check rests on and whether a decision on it asks the source check. A check whose sources are not all named
     * and a check that rests on no source are withheld before any source is asked.
     */
    record ProofCase(String name, @Nullable List<String> sourceKinds, boolean problemCites, boolean asksSources) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Arguments> proofCases() {
        var named = List.of("scm.pull-request.diff");
        var cases = List.of(
                new ProofCase("named", named, false, true),
                new ProofCase("named, with a cited problem", named, true, true),
                new ProofCase("unnamed", null, false, false),
                new ProofCase("unnamed, with a cited problem", null, true, false),
                new ProofCase("no source", List.of(), false, false),
                new ProofCase("only a cited problem", List.of(), true, true));
        return Stream.of(SourceUsePurpose.values())
                .flatMap(purpose -> cases.stream().map(proof -> Arguments.of(purpose, proof)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("proofCases")
    void shouldDecideFromTheSourceKindsAndWithholdARowWithoutThem(SourceUsePurpose purpose, ProofCase proof) {
        var sources = mock(ItemDescriptorRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, selected(), access, evidence(quotes));
        var full = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .aboutAccountId(2L)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.NOT_MET)
                .recordedSourceKinds(
                        proof.sourceKinds() == null ? null : proof.sourceKinds().toArray(String[]::new))
                .build();
        when(access.permitsAll(eq(1L), anyCollection(), eq(purpose))).thenReturn(Set.of(full.getId()));
        if (proof.problemCites())
            stubQuotes(
                    quotes,
                    full.getId(),
                    row(full.getId(), UUID.randomUUID(), AdmittedResultFixtures.citation("docs.document.core")));
        var facts = full.facts();

        if (!proof.asksSources()) {
            assertThat(authorization.permitsAll(1, List.of(facts), purpose)).isEmpty();
            verifyNoInteractions(sources);
            return;
        }
        for (boolean permitted : List.of(false, true)) {
            when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(permitted);
            assertThat(authorization.permitsAll(1, List.of(facts), purpose))
                    .isEqualTo(permitted ? Set.of(full.getId()) : Set.of());
        }
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldRejectDamagedProblemProofEvenWhenResultCitationsAreVerified(SourceUsePurpose purpose) {
        var sources = mock(ItemDescriptorRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, selected(), access, evidence(quotes));
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(CheckOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"scm.pull-request.core"})
                .build();
        // Every source is usable, so only the proof itself can refuse the delivery.
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        when(access.permitsAll(1, List.of(check.facts()), purpose)).thenReturn(Set.of(check.getId()));
        var intact = AdmittedResultFixtures.citation("scm.pull-request.core");
        var ofCheck = row(check.getId(), null, intact);
        stubQuotes(quotes, check.getId(), ofCheck, row(check.getId(), UUID.randomUUID(), intact));
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .containsExactly(check.getId());

        var damaged = new EvidenceCitation(
                intact.sourceKind(),
                intact.sourcePath(),
                intact.path(),
                null,
                null,
                1,
                1,
                intact.quote(),
                new CitationProof(CitationVerificationStatus.VERIFIED, "a".repeat(64), "0".repeat(64)),
                null);
        stubQuotes(quotes, check.getId(), ofCheck, row(check.getId(), UUID.randomUUID(), damaged));
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldCheckEachCitedSourceForANewDeliveryNotOnlyTheRecordedKinds(SourceUsePurpose purpose) {
        var sources = mock(ItemDescriptorRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, selected(), access, evidence(quotes));
        // Recorded kinds that disagree with the citations: only the citations decide a new delivery.
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(CheckOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"docs.document.core"})
                .build();
        stubQuotes(
                quotes,
                check.getId(),
                row(check.getId(), null, AdmittedResultFixtures.citation("scm.pull-request.core")));
        when(access.permitsAll(1, List.of(check.facts()), purpose)).thenReturn(Set.of(check.getId()));
        when(sources.isSourceUsePermitted(new SourceKind("docs.document.core"), purpose))
                .thenReturn(true);

        assertThat(authorization.permitsAll(1, List.of(check.facts()), purpose)).containsExactly(check.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldShowAResultThatOnlyConsultedUsableSourcesButNeverDeliverItAnew(SourceUsePurpose purpose) {
        var sources = mock(ItemDescriptorRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, selected(), access, evidence(quotes));
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(CheckOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"scm.pull-request.diff"})
                .build();
        when(access.permitsAll(1, List.of(check.facts()), purpose)).thenReturn(Set.of(check.getId()));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        // Every source it rests on is usable, so it is shown and may be reused; a new delivery needs citations.
        assertThat(authorization.permitsAll(1, List.of(check.facts()), purpose)).containsExactly(check.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(check), purpose))
                .isEmpty();
    }

    /** The stored row of {@code cited}: a quote of the check itself, or of one of its problems. */
    private static Evidence row(UUID checkId, @Nullable UUID problemId, EvidenceCitation cited) {
        var proof = Objects.requireNonNull(cited.verification());
        return Evidence.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .checkId(checkId)
                .problemId(problemId)
                .use(EvidenceUse.CLAIM)
                .source(cited.sourceKind().value())
                .sourcePath(cited.sourcePath())
                .path(cited.path())
                .from(cited.startLine())
                .to(cited.endLine())
                .quote(cited.quote())
                .digest(proof.quoteSha256())
                .sourceDigest(proof.itemSha256())
                .build();
    }

    private static void stubQuotes(EvidenceRepository quotes, UUID checkId, Evidence... rows) {
        when(quotes.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(1, List.of(checkId)))
                .thenReturn(List.of(rows));
    }

    private static CheckEvidenceQueryService evidence(EvidenceRepository quotes) {
        return new CheckEvidenceQueryService(quotes, new JsonMapper());
    }

    private WorkDeclarations selected() {
        var work = mock(WorkDeclarations.class);
        var selected = mock(WorkDeclarations.Declaration.class);
        Mockito.lenient()
                .when(selected.sources())
                .thenReturn(Set.of(
                        new SourceKind("scm.pull-request.diff"),
                        new SourceKind("scm.pull-request.core"),
                        new SourceKind("docs.document.core")));
        Mockito.lenient().when(work.selected(eq(1L), any())).thenReturn(Map.of(0L, selected));
        return work;
    }
}
