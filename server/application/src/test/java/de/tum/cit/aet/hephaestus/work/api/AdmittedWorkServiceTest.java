package de.tum.cit.aet.hephaestus.work.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Preview;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class AdmittedWorkServiceTest extends BaseUnitTest {
    private static final IntegrationKind TOOL =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");
    private static final ItemKind KIND = new ItemKind("docs.document");
    private final WorkDirectoryIndex index = mock(WorkDirectoryIndex.class);
    private final PersonAct person = mock(PersonAct.class);
    private final ItemReferenceSource reader = mock(ItemReferenceSource.class);
    private final ActivityOutcomes outcomes = mock(ActivityOutcomes.class);
    private final AdmittedWorkService work;

    AdmittedWorkServiceTest() {
        when(person.requireSelf()).thenReturn(9L);
        var manifest = mock(IntegrationManifest.class);
        when(manifest.kind()).thenReturn(TOOL);
        when(manifest.reviewContribution())
                .thenReturn(new IntegrationManifest.ReviewContribution(Set.of(KIND), Map.of(), Map.of()));
        work = new AdmittedWorkService(
                index,
                new IntegrationManifestRegistry(List.of(manifest)),
                mock(ItemOrigins.References.class),
                List.of(reader),
                List.of(),
                outcomes,
                new SystemSecrets(new SecurityProperties("k".repeat(32), null, 1, null, null, false, 100, null, false)),
                Clock.systemUTC());
    }

    private static Candidate row(long id, @Nullable Long parent) {
        return new Candidate(4, id, KIND.value(), id + 1000, parent, null, 7L, TOOL.name(), null, null, null);
    }

    private static Preview preview(long connection) {
        var visible = new ProviderReference.Visible(
                "AVAILABLE",
                "native",
                KIND.value(),
                ProviderReference.Origin.connection(connection, TOOL, "https://docs.example"),
                new ProviderReference.Noun("page", "pages"),
                null,
                "Visible page",
                null,
                null,
                null,
                null,
                null,
                null);
        return new Preview(visible, Instant.EPOCH, "r42", "UPDATED");
    }

    @Test
    void shouldSeekPastWithheldRowsAndBindTheLastVisiblePositionToOneReaderAndWorkspace() {
        var withheld = LongStream.range(0, WorkDirectoryIndex.BATCH)
                .mapToObj(i -> row(200 - i, null))
                .toList();
        when(index.page(4, person, Long.MAX_VALUE)).thenReturn(withheld);
        var rows = List.of(row(90, null), row(88, null), row(87, null));
        when(index.page(4, person, withheld.getLast().id())).thenReturn(rows);
        when(reader.preview(4, 9, rows.stream().map(Candidate::ref).toList()))
                .thenReturn(Map.of(90L, preview(7), 88L, preview(8), 87L, preview(7)));
        var page = work.list(4, person, null, 1);
        assertThat(page.content()).extracting(AdmittedWorkItemDTO::id).containsExactly("90");
        var cursor = Objects.requireNonNull(page.nextCursor());
        assertThatThrownBy(() -> work.list(5, person, cursor, 1)).isInstanceOf(InvalidInputException.class);
        var other = mock(PersonAct.class);
        when(other.requireSelf()).thenReturn(10L);
        assertThatThrownBy(() -> work.list(4, other, cursor, 1)).isInstanceOf(InvalidInputException.class);
        var rest = rows.subList(1, 3);
        when(index.page(4, person, 90)).thenReturn(rest);
        when(reader.preview(4, 9, rest.stream().map(Candidate::ref).toList()))
                .thenReturn(Map.of(88L, preview(8), 87L, preview(7)))
                .thenReturn(Map.of());
        var next = work.list(4, person, cursor, 1);
        assertThat(next.content()).extracting(AdmittedWorkItemDTO::id).containsExactly("87");
        assertThat(next.nextCursor()).isNull();
        assertThat(work.list(4, person, cursor, 1).content()).isEmpty();
    }

    @Test
    void shouldRequireBothEndsOfEachRelationAndBoundTheAdmittedChildren() {
        var root = row(2, 1L);
        var parent = row(1, null);
        when(index.item(4, person, 2)).thenReturn(Optional.of(root));
        when(index.item(4, person, 1)).thenReturn(Optional.of(parent));
        when(reader.preview(4, 9, List.of(root.ref())))
                .thenReturn(Map.of(2L, preview(7)))
                .thenReturn(Map.of());
        when(reader.preview(4, 9, List.of(parent.ref()))).thenReturn(Map.of(1L, preview(8)));
        var children = LongStream.rangeClosed(3, 16).mapToObj(id -> row(id, 2L)).toList();
        when(index.children(4, person, 2, 7, Long.MAX_VALUE)).thenReturn(children);
        var admitted = new HashMap<Long, Preview>();
        for (var child : children) if (child.id() > 3) admitted.put(child.id(), preview(7));
        when(reader.preview(4, 9, children.stream().map(Candidate::ref).toList()))
                .thenReturn(admitted);
        var mine = new ActivityOutcomes.ActivityOutcomeDTO(
                UUID.randomUUID(), Instant.EPOCH, List.of(UUID.randomUUID()), Map.of("MET", 1));
        when(outcomes.forReader(4, 9, List.of(2L))).thenReturn(Map.of(2L, mine));
        var opened = work.detail(4, person, "2");
        assertThat(opened.outcome()).isEqualTo(mine);
        assertThat(opened.revision()).isEqualTo("r42");
        assertThat(opened.item().lastActivityAt()).isEqualTo(Instant.EPOCH);
        assertThat(opened.relations()).hasSize(10).allMatch(link -> link.kind() == WorkRelationKind.CHILD);
        assertThat(opened.relations().getFirst().item().id()).isEqualTo("4");
        assertThatThrownBy(() -> work.detail(4, person, "2")).isInstanceOf(EntityNotFoundException.class);
        verify(outcomes).forReader(4, 9, List.of(2L));
    }
}
