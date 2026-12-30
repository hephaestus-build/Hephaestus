package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class DocumentCaseAccessTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseAStoredCaseBeforeReadingAnotherImportOrAnUnboundDocument(boolean hold) {
        var items = mock(ProductItemQuery.class);
        var source = mock(CaseSource.class);
        var admins = mock(StandingWorkspaceAccess.class);
        when(admins.mayAdminister(7L, 9L)).thenReturn(true);
        var access = new CaseAccess(
                mock(),
                mock(),
                source,
                mock(),
                items,
                admins,
                mock(),
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                new PracticeTrialProperties(Duration.ofDays(1), 1));
        var deps = new CaseAccess.Dependencies(
                1L,
                DocumentEvents.DOCUMENT.value(),
                22L,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                Set.of(),
                List.of());
        var saved = new CaseAccess.Capture(
                UUID.randomUUID(),
                7L,
                9L,
                42L,
                "version",
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(60),
                "digest",
                deps);
        for (var item : List.of(
                new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 101L, null, null, 23L, "QUILLROOM"),
                new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 101L, null, null, 21L, "OUTLINE"),
                new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 101L, null, null))) {
            when(items.find(7L, 42L)).thenReturn(Optional.of(item));
            assertThat(access.check(saved, hold)).isEqualTo(CaseAccess.Access.ENDED);
        }
        verifyNoInteractions(source);
    }
}
