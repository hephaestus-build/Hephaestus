package de.tum.cit.aet.hephaestus.reviews.adapter;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultEvidenceQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.List;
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
import tools.jackson.databind.json.JsonMapper;

class EvidenceDeliveryAuthorizationTest extends BaseUnitTest {
    @Test
    void keepsVerifiedDeliveryIndependentOfRuntimeJobRetention() {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(quotes));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .aboutAccountId(2L)
                .aboutRole("AUTHOR")
                .recordedSourceKinds(new String[] {"docs.document.core"})
                .build();
        stubQuotes(
                quotes,
                result.getId(),
                row(result.getId(), null, AdmittedResultFixtures.citation("docs.document.core")));
        when(access.permitsAll(1, List.of(result.facts()), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(any(), eq(SourceUsePurpose.CONVERSATIONAL_MENTORING)))
                .thenReturn(true);
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .containsExactly(result.getId());
        result = resultBuilder(result).evidenceVersion((short) 0).build();
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
        when(access.permitsAll(1, List.of(result.facts()), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Set.of());
        assertThat(authorization.permits(1, result, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThat(authorization.permits(9, result, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
    }

    @Test
    void shouldReadMigratedWordsWithoutCertifyingThemForNewUse() {
        var access = mock(CitedSourceAccess.class);
        var authorization = new EvidenceDeliveryAuthorization(
                mock(ClasspathSourceCatalogRegistry.class), access, evidence(mock(EvidenceRepository.class)));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .evidenceVersion((short) 0)
                .build();
        when(access.permitsAllHistory(1, List.of(result.facts()), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .thenReturn(Set.of(result.getId()));
        assertThat(authorization.permits(1, result, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
        assertThat(authorization.permits(1, result, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(authorization.permits(1, result, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThat(authorization.permits(2, result, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldAuthorizeProblemOnlyProofWhenEveryCitationAndLiveAccessPermitUse(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(quotes));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .aboutAccountId(2L)
                .aboutRole("AUTHOR")
                .outcome(ResultOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"scm.pull-request.core"})
                .build();
        stubQuotes(
                quotes,
                result.getId(),
                row(result.getId(), UUID.randomUUID(), AdmittedResultFixtures.citation("scm.pull-request.core")));
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .containsExactly(result.getId());
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(false);
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .containsExactly(result.getId());
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of());
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    /**
     * What a result rests on and whether a decision on it asks the source check. A result whose sources are not all named
     * and a result that rests on no source are withheld before any source is asked.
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
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(quotes));
        var full = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .aboutAccountId(2L)
                .aboutRole("AUTHOR")
                .outcome(ResultOutcome.NOT_MET)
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
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(quotes));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"scm.pull-request.core"})
                .build();
        // Every source is usable, so only the proof itself can refuse the delivery.
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        var intact = AdmittedResultFixtures.citation("scm.pull-request.core");
        var ofResult = row(result.getId(), null, intact);
        stubQuotes(quotes, result.getId(), ofResult, row(result.getId(), UUID.randomUUID(), intact));
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .containsExactly(result.getId());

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
        stubQuotes(quotes, result.getId(), ofResult, row(result.getId(), UUID.randomUUID(), damaged));
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldCheckEachCitedSourceForANewDeliveryNotOnlyTheRecordedKinds(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(quotes));
        // Recorded kinds that disagree with the citations: only the citations decide a new delivery.
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"docs.document.core"})
                .build();
        stubQuotes(
                quotes,
                result.getId(),
                row(result.getId(), null, AdmittedResultFixtures.citation("scm.pull-request.core")));
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(new SourceKind("docs.document.core"), purpose))
                .thenReturn(true);

        assertThat(authorization.permitsAll(1, List.of(result.facts()), purpose))
                .containsExactly(result.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldShowAResultThatOnlyConsultedUsableSourcesButNeverDeliverItAnew(SourceUsePurpose purpose) {
        var sources = mock(ClasspathSourceCatalogRegistry.class);
        var access = mock(CitedSourceAccess.class);
        var quotes = mock(EvidenceRepository.class);
        var authorization = new EvidenceDeliveryAuthorization(sources, access, evidence(quotes));
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .outcome(ResultOutcome.NOT_MET)
                .recordedSourceKinds(new String[] {"scm.pull-request.diff"})
                .build();
        when(access.permitsAll(1, List.of(result.facts()), purpose)).thenReturn(Set.of(result.getId()));
        when(sources.isSourceUsePermitted(any(), eq(purpose))).thenReturn(true);

        // Every source it rests on is usable, so it is shown and may be reused; a new delivery needs citations.
        assertThat(authorization.permitsAll(1, List.of(result.facts()), purpose))
                .containsExactly(result.getId());
        assertThat(authorization.permitsForNewDelivery(1, List.of(result), purpose))
                .isEmpty();
    }

    /** The stored row of {@code cited}: a quote of the result itself, or of one of its problems. */
    private static Evidence row(UUID resultId, @Nullable UUID problemId, EvidenceCitation cited) {
        var proof = Objects.requireNonNull(cited.verification());
        return Evidence.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .resultId(resultId)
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

    private static void stubQuotes(EvidenceRepository quotes, UUID resultId, Evidence... rows) {
        when(quotes.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(1, List.of(resultId)))
                .thenReturn(List.of(rows));
    }

    private static ResultEvidenceQueryService evidence(EvidenceRepository quotes) {
        return new ResultEvidenceQueryService(quotes, new JsonMapper());
    }
}
