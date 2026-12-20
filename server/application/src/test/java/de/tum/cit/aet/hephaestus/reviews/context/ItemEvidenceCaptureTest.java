package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.context.CaptureConsentRefusedException;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ItemEvidenceCaptureTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldRejectItemsWithoutExactlyOneCaptureOwner(int owners) {
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var first = mock(ItemSource.class);
        var second = mock(ItemSource.class);
        when(first.supports(item)).thenReturn(owners == 2);
        when(second.supports(item)).thenReturn(owners == 2);
        var registry = new ClasspathSourceCatalogRegistry(new JsonMapper(), Clock.systemUTC());
        var contexts = new ItemEvidenceCapture(
                List.of(first, second),
                registry,
                new JobFolderIndexBuilder(registry, new JsonMapper(), Clock.systemUTC()));
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                Set.of(new SourceKind("docs.document.core")),
                registry.current().version().value(),
                3);
        assertThatThrownBy(() -> contexts.prepare(snapshot, capture))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The item must have exactly one installed capture source");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCaptureOnlySourcesPermittedForAutomatedReview(boolean permitted) {
        var mapper = new JsonMapper();
        var registry = mock(ClasspathSourceCatalogRegistry.class);
        var catalog = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        var kind = new SourceKind("docs.document.core");
        when(registry.current()).thenReturn(catalog.current());
        when(registry.catalogDigest()).thenReturn(catalog.catalogDigest());
        when(registry.requireSource(kind)).thenReturn(catalog.requireSource(kind));
        when(registry.isSourceUsePermitted(kind, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(permitted);
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var owner = mock(ItemSource.class);
        when(owner.supports(item)).thenReturn(true);
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                2,
                Set.of(kind),
                catalog.current().version().value(),
                3,
                Set.of("frozen/context.md"));
        if (permitted) when(owner.capture(snapshot, capture)).thenReturn(CaptureContribution.empty());
        var contexts = new ItemEvidenceCapture(
                List.of(owner), registry, new JobFolderIndexBuilder(registry, mapper, Clock.systemUTC()));
        try (var prepared = contexts.prepare(snapshot, capture)) {
            var state = Objects.requireNonNull(prepared.manifest())
                    .sources()
                    .getFirst()
                    .state();
            if (permitted) assertThat(state).isInstanceOf(SourceCaptureState.Available.class);
            else {
                assertThat(state)
                        .isEqualTo(new SourceCaptureState.Unavailable(SourceAbsenceReason.GOVERNANCE_NOT_EFFECTIVE));
                verify(owner, never()).capture(any(), any());
            }
        }
    }

    /** What {@code prepare} throws when the item's source fails the capture of its one requested source. */
    private Throwable prepareFailing(RuntimeException failure) {
        var mapper = new JsonMapper();
        var registry = mock(ClasspathSourceCatalogRegistry.class);
        var catalog = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        var kind = new SourceKind("docs.document.core");
        when(registry.current()).thenReturn(catalog.current());
        when(registry.requireSource(kind)).thenReturn(catalog.requireSource(kind));
        when(registry.isSourceUsePermitted(kind, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(true);
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var owner = mock(ItemSource.class);
        when(owner.supports(item)).thenReturn(true);
        when(owner.capture(any(), any())).thenThrow(failure);
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                2,
                Set.of(kind),
                catalog.current().version().value(),
                3);
        var contexts = new ItemEvidenceCapture(
                List.of(owner), registry, new JobFolderIndexBuilder(registry, mapper, Clock.systemUTC()));
        return catchThrowable(() -> contexts.prepare(snapshot, capture));
    }

    /** Capture reads one source at a time, so a person's refusal names the source it stopped. */
    @Test
    void shouldNameTheSourceThatAPersonsConsentRefused() {
        var refusal = new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "A contributor has withheld consent");

        assertThat(prepareFailing(new IllegalStateException("wrapped", refusal)))
                .isInstanceOfSatisfying(CaptureConsentRefusedException.class, refused -> {
                    assertThat(refused.source()).isEqualTo(new SourceKind("docs.document.core"));
                    assertThat(refused.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD);
                });
    }

    @Test
    void shouldLeaveAnyOtherCaptureFailureAsTheSourceThrewIt() {
        var failure = new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "The capture failed");

        assertThat(prepareFailing(failure)).isSameAs(failure);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRejectAContractThatDoesNotMatchTheItem(boolean wrongVersion) {
        var mapper = new JsonMapper();
        var registry = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var owner = mock(ItemSource.class);
        when(owner.supports(item)).thenReturn(true);
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                Set.of(new SourceKind(wrongVersion ? "docs.document.core" : "scm.pull-request.core")),
                wrongVersion ? "999.0.0" : registry.current().version().value(),
                3);
        var contexts = new ItemEvidenceCapture(
                List.of(owner), registry, new JobFolderIndexBuilder(registry, mapper, Clock.systemUTC()));
        assertThatThrownBy(() -> contexts.prepare(snapshot, capture))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("The requested source contract does not match the item");
        verify(owner, never()).capture(any(), any());
    }

    @Test
    void shouldReleaseTheFirstContributionWhenTheSecondSourceRefusesConsent() {
        var mapper = new JsonMapper();
        var clock = Clock.fixed(Instant.parse("2026-10-14T00:00:00Z"), ZoneOffset.UTC);
        var registry = new ClasspathSourceCatalogRegistry(mapper, clock);
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var owner = mock(ItemSource.class);
        when(owner.supports(item)).thenReturn(true);
        var core = new SourceKind("scm.pull-request.core");
        var diff = new SourceKind("scm.pull-request.diff");
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                Set.of(core, diff),
                registry.current().version().value(),
                3);
        var released = new AtomicBoolean();
        when(owner.capture(any(), any()))
                .thenReturn(contributionWithCleanup(() -> released.set(true)))
                .thenThrow(new ItemCaptureException(
                        ItemCaptureCode.CONSENT_WITHHELD, "A contributor has withheld consent"));
        var contexts =
                new ItemEvidenceCapture(List.of(owner), registry, new JobFolderIndexBuilder(registry, mapper, clock));

        assertThatThrownBy(() -> contexts.prepare(snapshot, capture))
                .isInstanceOfSatisfying(CaptureConsentRefusedException.class, refused -> {
                    assertThat(refused.source()).isEqualTo(diff);
                    assertThat(refused.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD);
                });
        assertThat(released).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReleaseCapturedInputsAndPreserveTheOriginalFailureWhenIndexingFails(boolean cleanupFails) {
        var registry = new ClasspathSourceCatalogRegistry(new JsonMapper(), Clock.systemUTC());
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var owner = mock(ItemSource.class);
        when(owner.supports(item)).thenReturn(true);
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                Set.of(new SourceKind("docs.document.core")),
                registry.current().version().value(),
                3);
        var released = new AtomicBoolean();
        var cleanupFailure = new IllegalStateException("cleanup failed");
        var contribution = contributionWithCleanup(() -> {
            released.set(true);
            if (cleanupFails) throw cleanupFailure;
        });
        when(owner.capture(snapshot, capture)).thenReturn(contribution);
        var manifests = mock(JobFolderIndexBuilder.class);
        var failure = new IllegalArgumentException("index rejected");
        when(manifests.build(any(), any())).thenThrow(failure);
        var contexts = new ItemEvidenceCapture(List.of(owner), registry, manifests);
        assertThatThrownBy(() -> contexts.prepare(snapshot, capture)).isSameAs(failure);
        assertThat(released).isTrue();
        assertThat(failure.getSuppressed())
                .containsExactly(cleanupFails ? new Throwable[] {cleanupFailure} : new Throwable[0]);
    }

    private static CaptureContribution contributionWithCleanup(AutoCloseable cleanup) {
        return new CaptureContribution(
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), cleanup, Map.of(),
                List.of(), List.of(), List.of());
    }

    @Test
    void shouldValidateTheEntirePlanBeforeCapturingAnySource() {
        var mapper = new JsonMapper();
        var registry = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        var snapshot = mock(ItemSnapshot.class);
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null);
        when(snapshot.item()).thenReturn(item);
        var owner = mock(ItemSource.class);
        when(owner.supports(item)).thenReturn(true);
        var capture = new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                Set.of(new SourceKind("scm.pull-request.core"), new SourceKind("zz.uninstalled.source")),
                "3.1.0",
                3);
        var contexts = new ItemEvidenceCapture(
                List.of(owner), registry, new JobFolderIndexBuilder(registry, mapper, Clock.systemUTC()));
        assertThatThrownBy(() -> contexts.prepare(snapshot, capture)).isInstanceOf(IllegalArgumentException.class);
        verify(owner, never()).capture(any(), any());
    }

    @Test
    void shouldRejectASelectedSourceOutsideThePermittedPlan() {
        var core = new SourceKind("scm.pull-request.core");
        var diff = new SourceKind("scm.pull-request.diff");
        assertThatThrownBy(() -> new CaptureRequest(
                        UUID.randomUUID(), UUID.randomUUID(), 0, Set.of(diff), "3.1.0", 3, null, Set.of(core)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Selected capture sources are outside the permitted plan");
    }
}
