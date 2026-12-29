package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup.WorkspaceSources.Source;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ScmReferencesTest extends BaseUnitTest {
    private static final String SERVER = "https://code.example:8443";
    private final WorkspaceSources connections = mock(WorkspaceSources.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final ScmReferences references = new ScmReferences(
            connections,
            ScmLabelFixtures.manifests(),
            providers,
            new WorkReferences(ScmLabelFixtures.manifests(), ScmLabelFixtures.descriptors()));

    private void connect(IntegrationKind kind) {
        when(connections.activeSources(4L)).thenReturn(List.of(new Source(8L, kind.scmProviderType(), SERVER, "")));
        var type = kind.scmProviderType();
        when(providers.atOrigins(type, Set.of(SERVER)))
                .thenReturn(List.of(new IdentityProviderLookup.Provider(7L, type, SERVER)));
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB,atlas/web,/pull/7,#7,pull request,team",
        "GITLAB,atlas/tools/web,/-/merge_requests/7,!7,merge request,group"
    })
    void shouldVerifyTheOriginAndUseTheToolsWords(
            IntegrationKind kind, String path, String suffix, String label, String noun, String team) {
        connect(kind);
        var page = references.page(4L);
        var url = SERVER + "/" + path;
        var repository = (Visible) page.repository(7L, 9L, path, url);
        assertThat(repository.url()).isEqualTo(url);
        var item =
                (Visible) page.work(7L, 11L, ScmItemEvents.PULL_REQUEST, 7, "Cursor", url + suffix, true, repository);
        assertThat(item.nativeLabel()).isEqualTo(label);
        assertThat(item.url()).isEqualTo(url + suffix);
        assertThat(item.title()).isEqualTo("Cursor");
        assertThat(item.noun().one()).isEqualTo(noun);
        assertThat(item.state()).isNull();
        assertThat(item.place()).isEqualTo(repository.asPlace());
        assertThat(((Visible) page.team(7L, 19L, "Design", "design")).noun().one())
                .isEqualTo(team);
        assertThat(((Visible) page.person(7L, 3L, "sam", null, null, SERVER + "/sam")).url())
                .isEqualTo(SERVER + "/sam");
        assertThat(((Visible) page.person(7L, 3L, "sam", null, null, SERVER + "/other")).url())
                .isNull();
        assertThat(((Visible) page.repository(7L, 9L, path, "https://code.example/" + path)).url())
                .isNull();
        for (String bad : List.of(
                url + suffix + "0",
                url + suffix + "?query",
                url + suffix + "#comment",
                "https://wrong.example/" + path + suffix)) {
            assertThat(((Visible) page.work(7L, 11L, ScmItemEvents.PULL_REQUEST, 7, null, bad, false, repository))
                            .url())
                    .isNull();
        }
        var withheld = (Visible) page.work(
                7L, 11L, ScmItemEvents.PULL_REQUEST, 7, null, url + suffix, false, ProviderReference.UNAVAILABLE);
        assertThat(withheld.place()).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(withheld.url()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB,atlas/web,/pull/7,/issues/7,#pullrequestreview-123,#discussion",
        "GITLAB,atlas/tools/web,/-/merge_requests/7,/-/issues/7,#discussion,#pullrequestreview-123"
    })
    void shouldKeepReviewLinksOnlyOnTheParentRequest(
            IntegrationKind kind, String path, String route, String issue, String anchor, String otherAnchor) {
        connect(kind);
        var page = references.page(4L);
        var repository = page.repository(7L, 9L, path);
        var review = ScmItemEvents.PULL_REQUEST_REVIEW;
        var root = SERVER + "/" + path;
        var parent = root + route;
        for (String url : List.of(parent, parent + anchor)) {
            var item = (Visible) page.work(7L, 11L, review, 7, null, url, false, repository);
            assertThat(item.kind()).isEqualTo(review.value());
            assertThat(item.url()).isEqualTo(url);
        }
        for (String bad : List.of(
                "https://wrong.example/" + path + route + anchor,
                root + "other" + route + anchor,
                root + issue + anchor,
                parent + "0" + anchor,
                parent + "?query" + anchor,
                parent + otherAnchor,
                parent + anchor + "extra",
                parent + "#pullrequestreview-0",
                parent + "#")) {
            assertThat(((Visible) page.work(7L, 11L, review, 7, null, bad, false, repository)).url())
                    .isNull();
        }
    }

    @Test
    void shouldRejectMissingAndAmbiguousConnections() {
        connect(IntegrationKind.GITHUB);
        var first = new Source(8L, IntegrationKind.GITHUB.scmProviderType(), SERVER, "");
        when(connections.activeSources(4L)).thenReturn(List.of(first, new Source(9L, first.type(), SERVER, "")));
        var page = references.page(4L);
        assertThat(page.repository(7L, 9L, "hidden/name")).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.person(7L, 1L, "private", null, null, null)).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.team(7L, 1L, "private", null)).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.work(7L, 1L, ScmItemEvents.ISSUE, 1, "private", null, false, ProviderReference.UNAVAILABLE))
                .isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(references.page(5L).repository(7L, 9L, "foreign")).isEqualTo(ProviderReference.UNAVAILABLE);
    }

    @Test
    void shouldResolveAWholePageWithOneRepositoryAccessCheckAndNoPrivateFieldsOnRefusal() {
        connect(IntegrationKind.GITHUB);
        var queries = mock(ScmItemQueryRepository.class);
        var access = mock(RepositoryReadAccess.class);
        var source = new ScmItemReferences(queries, access, references);
        var ids = LongStream.rangeClosed(1, 100).boxed().toList();
        var items = ids.stream()
                .map(id -> new ItemRef(4L, id, ScmItemEvents.REPOSITORY, id, null, null))
                .toList();
        var rows = ids.stream()
                .map(id -> {
                    var row = mock(ScmItemQueryRepository.ReferenceRow.class);
                    when(row.getRepositoryId()).thenReturn(id);
                    return row;
                })
                .toList();
        when(queries.references(4L, ids, ScmItemAccess.KINDS)).thenReturn(rows);
        when(access.confirmedForAll(eq(4L), eq(ids), any())).thenReturn(Set.of());
        assertThat(source.references(4L, 51L, items)).isEmpty();
        verify(queries).references(4L, ids, ScmItemAccess.KINDS);
        verify(access).confirmedForAll(eq(4L), eq(ids), any());
        verify(connections).activeSources(4L);
        verify(providers).atOrigins(IntegrationKind.GITHUB.scmProviderType(), Set.of(SERVER));
    }
}
