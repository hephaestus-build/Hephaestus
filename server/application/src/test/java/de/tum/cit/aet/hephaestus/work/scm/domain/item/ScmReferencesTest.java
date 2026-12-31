package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository.FeatureLevels;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.quality.Strictness;

class ScmReferencesTest extends BaseUnitTest {
    private static final String SERVER = "https://code.example:8443";
    private final RepositorySources connections = mock(RepositorySources.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final RepositoryMonitors repositories = mock(RepositoryMonitors.class);
    private final ScmReferences references = new ScmReferences(
            connections,
            repositories,
            ScmLabelFixtures.manifests(),
            providers,
            new WorkReferences(ScmLabelFixtures.manifests(), ScmLabelFixtures.descriptors()));

    private void connect(IntegrationKind kind) {
        when(connections.providerIds(4L)).thenReturn(Map.of(8L, 7L));
        var type = kind.scmProviderType();
        when(providers.requireByIds(Set.of(7L)))
                .thenReturn(Map.of(7L, new IdentityProviderLookup.Provider(7L, type, SERVER)));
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
        var base = url + (kind.equals(IntegrationKind.GITHUB) ? "/" : "/-/");
        var links = new ScmLinks(ScmLabelFixtures.manifests());
        var sha = "c".repeat(40);
        assertThat(links.file(item, sha, "folder/a b#1.txt")).isEqualTo(base + "blob/" + sha + "/folder/a%20b%231.txt");
        assertThat(links.file(item, sha, "../private")).isNull();
        assertThat(links.commit(item, "main")).isNull();
        var anchor = kind.equals(IntegrationKind.GITHUB) ? "#discussion_r123" : "#note_123";
        assertThat(links.comment(item, url + suffix + anchor)).isEqualTo(url + suffix + anchor);
        assertThat(links.comment(item, url + suffix + "0" + anchor)).isNull();
        assertThat(links.check(item, base + "jobs/1?secret")).isNull();
        if (kind.equals(IntegrationKind.GITLAB)) {
            assertThat(links.pipeline(item, "/" + path + "/-/jobs/123")).isEqualTo(base + "jobs/123");
            assertThat(links.pipeline(item, "/other/repo/-/jobs/123")).isNull();
        }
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
        when(connections.providerIds(4L)).thenReturn(Map.of(8L, 7L, 9L, 7L));
        var levels = new FeatureLevels(Set.of(), Set.of(), null);
        when(repositories.repositories(4L))
                .thenReturn(List.of(new MonitoredRepository(
                        1L, 9L, 12L, 1L, 7L, "group/project", null, false, true, null, levels)));
        var page = references.page(4L);
        var place = (Visible) page.repository(7L, 12L, "group/project");
        assertThat(place.origin().sourceKey()).isEqualTo("9");
        var first = page.onConnection(8L);
        assertThat(((Visible) first.repository(7L, 10L, "other/project"))
                        .origin()
                        .sourceKey())
                .isEqualTo("8");
        assertThat(page.onConnection(10L).repository(7L, 12L, "group/project"))
                .isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(first.work(7L, 1L, ScmItemEvents.ISSUE, 1, "private", null, false, place))
                .isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.repository(7L, 9L, "hidden/name")).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.person(7L, 1L, "private", null, null, null)).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.team(7L, 1L, "private", null)).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(page.work(7L, 1L, ScmItemEvents.ISSUE, 1, "private", null, false, ProviderReference.UNAVAILABLE))
                .isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(references.page(5L).repository(7L, 9L, "foreign")).isEqualTo(ProviderReference.UNAVAILABLE);
    }

    @Test
    void shouldResolveAnAddressThatTwoAccountsReadAndRefuseOneThatNamesTwoItems() {
        var active = mock(ActiveConnections.class);
        var queries = mock(ScmItemRows.class);
        var resolver = new ScmItemUrlResolver(active, ScmLabelFixtures.manifests(), queries);
        when(active.activeSources(4L)).thenReturn(List.of(gitLab(8L, 22L, SERVER), gitLab(9L, 33L, SERVER)));
        var row = ScmItemRowFixtures.work(
                ScmItemRowFixtures.repository(4L, 35L, 30L, "GITLAB", 9L), 45L, ScmItemEvents.PULL_REQUEST, 50L);
        when(queries.atAddress(eq(4L), eq(8L), eq("GITLAB"), eq(SERVER), any())).thenReturn(List.of());
        when(queries.atAddress(eq(4L), eq(9L), eq("GITLAB"), eq(SERVER), any())).thenReturn(List.of(row));
        var url = SERVER + "/group/project/-/merge_requests/3";
        assertThat(resolver.resolve(4L, url, null))
                .contains(new ItemRef(4L, 45L, ScmItemEvents.PULL_REQUEST, 50L, 35L, 9L, "GITLAB"));
        assertThat(resolver.resolve(4L, url, "8")).isEmpty();
        when(queries.atAddress(eq(4L), eq(8L), eq("GITLAB"), eq(SERVER), any())).thenReturn(List.of(row));
        assertThat(resolver.resolve(4L, url, null))
                .contains(new ItemRef(4L, 45L, ScmItemEvents.PULL_REQUEST, 50L, 35L, 9L, "GITLAB"));
        var second = ScmItemRowFixtures.work(
                ScmItemRowFixtures.repository(4L, 36L, 31L, "GITLAB", 8L), 46L, ScmItemEvents.PULL_REQUEST, 51L);
        when(queries.atAddress(eq(4L), eq(8L), eq("GITLAB"), eq(SERVER), any())).thenReturn(List.of(second));
        assertThat(resolver.resolve(4L, url, null)).isEmpty();
        assertThat(resolver.resolve(4L, url, "9"))
                .contains(new ItemRef(4L, 45L, ScmItemEvents.PULL_REQUEST, 50L, 35L, 9L, "GITLAB"));
    }

    private static ScmItemRows.Row repositoryRow(
            IntegrationKind kind, long itemId, long repositoryId, long connectionId) {
        return new ScmItemRows.Row(
                ScmItemRowFixtures.repository(4L, itemId, repositoryId, kind.name(), connectionId),
                new StoredRepository(repositoryId, 7L, repositoryId, "group/project", null, null),
                new IdentityProviderLookup.Provider(7L, kind.scmProviderType(), SERVER),
                null);
    }

    @ParameterizedTest
    @CsvSource({"GITHUB", "GITLAB"})
    void shouldPreviewOnlyWhatTheConnectionWithTheGrantKnows(IntegrationKind kind) {
        connect(kind);
        when(connections.providerIds(4L)).thenReturn(Map.of(8L, 7L, 9L, 7L));
        var queries = mock(ScmItemRows.class);
        var access = mock(RepositoryReadAccess.class);
        var source = new ScmItemReferences(queries, access, references);
        var repository = repositoryRow(kind, 40L, 51L, 9L);
        var row = new ScmItemRows.Row(
                ScmItemRowFixtures.work(repository.item(), 41L, ScmItemEvents.PULL_REQUEST, 61L),
                repository.repository(),
                repository.provider(),
                new StoredSource(
                        61L,
                        ScmItemEvents.PULL_REQUEST,
                        51L,
                        null,
                        3,
                        "Change",
                        null,
                        false,
                        false,
                        false,
                        false,
                        null,
                        null,
                        null,
                        "a".repeat(40)));
        when(queries.find(4L, List.of(41L))).thenReturn(List.of(row));
        when(queries.readers(4L, List.of(row))).thenReturn(Map.of(40L, List.of(8L, 9L)));
        var item = new ItemRef(4L, 41L, ScmItemEvents.PULL_REQUEST, 61L, 40L, 9L, kind.name());
        for (var refused : List.of(
                Map.<RepositoryReadAccess.Source, Set<Feature>>of(),
                Map.of(new RepositoryReadAccess.Source(9, 52), Feature.ALL),
                Map.of(new RepositoryReadAccess.Source(10, 51), Feature.ALL),
                Map.of(
                        new RepositoryReadAccess.Source(8, 51),
                        Set.of(Feature.ISSUES),
                        new RepositoryReadAccess.Source(9, 51),
                        Set.of(Feature.FILES)))) {
            when(access.features(4L, 1L)).thenReturn(refused);
            assertThat(source.preview(4L, 1L, List.of(item))).isEmpty();
        }
        for (long connection : List.of(8L, 9L)) {
            when(access.features(4L, 1L))
                    .thenReturn(Map.of(
                            new RepositoryReadAccess.Source(connection, 51),
                            Set.of(Feature.CHANGES),
                            new RepositoryReadAccess.Source(17 - connection, 51),
                            Set.of(Feature.FILES)));
            var preview =
                    Objects.requireNonNull(source.preview(4L, 1L, List.of(item)).get(41L));
            assertThat(((Visible) preview.reference()).origin().sourceKey()).isEqualTo(Long.toString(connection));
            // The files belong to the grant of the other connection.
            assertThat(preview.revision()).isNull();
        }
    }

    @Test
    void shouldResolveAWholePageWithOneRepositoryAccessCheckAndNoPrivateFieldsOnRefusal() {
        connect(IntegrationKind.GITHUB);
        var queries = mock(ScmItemRows.class);
        var access = mock(RepositoryReadAccess.class);
        var source = new ScmItemReferences(queries, access, references);
        var ids = LongStream.rangeClosed(1, 100).boxed().toList();
        var items = ids.stream()
                .map(id -> new ItemRef(4L, id, ScmItemEvents.REPOSITORY, id, null))
                .toList();
        var rows = ids.stream().map(id -> repositoryRow(IntegrationKind.GITHUB, id, id, 8L)).toList();
        when(queries.find(4L, ids)).thenReturn(rows);
        when(queries.readers(4L, rows))
                .thenReturn(ids.stream().collect(Collectors.toMap(Function.identity(), id -> List.of(8L))));
        when(access.features(4L, 51L)).thenReturn(Map.of());
        assertThat(source.references(4L, 51L, items)).isEmpty();
        verify(queries).find(4L, ids);
        verify(queries).readers(4L, rows);
        verify(access).features(4L, 51L);
        verify(connections).providerIds(4L);
        verify(providers).requireByIds(Set.of(7L));
    }
}
