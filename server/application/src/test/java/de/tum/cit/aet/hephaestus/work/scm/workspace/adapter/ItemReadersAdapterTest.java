package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems.Stored;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository.MonitorCandidate;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class ItemReadersAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 3L;
    private static final long PRIVATE_GITLAB = 14L;
    private static final long PRIVATE = 10L;
    private static final long OTHER_PRIVATE = 11L;
    private static final long OPEN = 12L;
    private static final long PUBLIC_GITLAB = 13L;
    private static final long GITHUB = 1L;
    private static final long GITLAB = 2L;
    private static final String PULL_REQUEST = "scm.pull_request";
    private static final String ISSUE = "scm.issue";

    private static final long PLACE = 100L;
    private static final long SAME_REPOSITORY = 101L;
    private static final long ISSUE_OF_SAME_REPOSITORY = 102L;
    private static final long PRIVATE_ELSEWHERE = 103L;
    private static final long PUBLIC_ISSUE = 104L;
    private static final long REMOVED = 105L;
    private static final long REFUSED = 106L;
    private static final long FILE_OF_SAME_REPOSITORY = 107L;
    private static final long GITLAB_PLACE = 109L;
    private static final long GITLAB_MERGE_REQUEST = 110L;
    private static final long GITLAB_ISSUE = 111L;
    private static final long PUBLIC_GITLAB_MERGE_REQUEST = 108L;

    @Mock
    private WorkItems work;

    @Mock
    private RepositoryReadAccess access;

    @Mock
    private RepositoryRepository repositories;

    @Mock
    private IdentityProviderLookup providers;

    @Mock
    private ScmItemSourceAccess sources;

    @Mock
    private WorkspaceTeamRepositorySettingsRepository settings;

    private ItemReadersAdapter readers;

    @BeforeEach
    void setUp() {
        readers = new ItemReadersAdapter(work, access, repositories, providers, sources, settings);
        var stored = Map.ofEntries(
                repository(PRIVATE),
                repository(OTHER_PRIVATE),
                repository(OPEN),
                repository(PUBLIC_GITLAB),
                repository(PRIVATE_GITLAB),
                item(GITLAB_PLACE, PULL_REQUEST, PRIVATE_GITLAB, null),
                item(GITLAB_MERGE_REQUEST, PULL_REQUEST, PRIVATE_GITLAB, null),
                item(GITLAB_ISSUE, ISSUE, PRIVATE_GITLAB, null),
                item(PUBLIC_GITLAB_MERGE_REQUEST, PULL_REQUEST, PUBLIC_GITLAB, null),
                item(PLACE, PULL_REQUEST, PRIVATE, null),
                item(SAME_REPOSITORY, PULL_REQUEST, PRIVATE, null),
                item(ISSUE_OF_SAME_REPOSITORY, ISSUE, PRIVATE, null),
                item(PRIVATE_ELSEWHERE, PULL_REQUEST, OTHER_PRIVATE, null),
                item(PUBLIC_ISSUE, ISSUE, OPEN, null),
                item(REMOVED, PULL_REQUEST, PRIVATE, Instant.EPOCH),
                item(REFUSED, PULL_REQUEST, PRIVATE, null),
                Map.entry(
                        FILE_OF_SAME_REPOSITORY,
                        new Stored(
                                FILE_OF_SAME_REPOSITORY, "scm.file", source(FILE_OF_SAME_REPOSITORY), PRIVATE, null)));
        lenient().when(work.items(eq(WORKSPACE), anySet())).thenAnswer(call -> {
            Set<Long> ids = call.getArgument(1);
            return stored.values().stream()
                    .filter(item -> ids.contains(item.id()))
                    .toList();
        });
        lenient().when(work.repositoryItemId(eq(WORKSPACE), anyLong())).thenAnswer(call -> {
            var item = stored.get(call.<Long>getArgument(1));
            return item == null ? null : item.parentId();
        });
        lenient()
                .when(sources.permits(
                        argThat(item -> item != null && item.itemId() != REFUSED),
                        eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(true);
        lenient().when(access.confirmedForAll(anyLong(), any(), any())).thenAnswer(call -> {
            Supplier<List<Long>> accounts = call.getArgument(2);
            assertThat(accounts.get()).isEmpty();
            Set<Long> asked = call.getArgument(1);
            return Stream.of(source(OPEN), source(PUBLIC_GITLAB))
                    .filter(asked::contains)
                    .collect(Collectors.toSet());
        });
        lenient().when(repositories.findMonitorCandidates(any())).thenAnswer(call -> {
            List<Long> ids = call.getArgument(0);
            return ids.stream()
                    .map(id -> new MonitorCandidate(
                            id,
                            id,
                            id == source(PUBLIC_GITLAB) || id == source(PRIVATE_GITLAB) ? GITLAB : GITHUB,
                            "team/app"))
                    .toList();
        });
        lenient()
                .when(providers.requireByIds(anySet()))
                .thenReturn(Map.of(
                        GITHUB,
                                new IdentityProviderLookup.Provider(
                                        GITHUB, IdentityProviderType.GITHUB, "https://github.com"),
                        GITLAB,
                                new IdentityProviderLookup.Provider(
                                        GITLAB, IdentityProviderType.GITLAB, "https://gitlab.example.com")));
    }

    @Test
    void shouldAllowOnlyWhatEveryReaderOfThePlaceCanCertainlyRead() {
        assertThat(readers.readableByEveryReaderOf(
                        WORKSPACE,
                        PLACE,
                        List.of(
                                PLACE,
                                SAME_REPOSITORY,
                                ISSUE_OF_SAME_REPOSITORY,
                                PRIVATE_ELSEWHERE,
                                PUBLIC_ISSUE,
                                PUBLIC_GITLAB_MERGE_REQUEST,
                                REMOVED,
                                REFUSED,
                                FILE_OF_SAME_REPOSITORY,
                                999L)))
                .containsExactlyInAnyOrder(
                        PLACE, SAME_REPOSITORY, ISSUE_OF_SAME_REPOSITORY, FILE_OF_SAME_REPOSITORY, PUBLIC_ISSUE);
    }

    @Test
    void shouldAllowOnlyTheSameKindInAGitLabProject() {
        assertThat(readers.readableByEveryReaderOf(
                        WORKSPACE, GITLAB_PLACE, List.of(GITLAB_PLACE, GITLAB_MERGE_REQUEST, GITLAB_ISSUE)))
                .containsExactlyInAnyOrder(GITLAB_PLACE, GITLAB_MERGE_REQUEST);
    }

    /** Anyone can read the public place, so its readers prove nothing about a private item. */
    @Test
    void shouldNotAllowAPrivateItemInAPublicPlace() {
        assertThat(readers.readableByEveryReaderOf(WORKSPACE, PUBLIC_ISSUE, List.of(SAME_REPOSITORY)))
                .isEmpty();
    }

    @Test
    void shouldAllowNothingWhenThePlaceIsUnknownOrRemoved() {
        assertThat(readers.readableByEveryReaderOf(WORKSPACE, 999L, List.of(PUBLIC_ISSUE)))
                .isEmpty();
        assertThat(readers.readableByEveryReaderOf(WORKSPACE, REMOVED, List.of(PUBLIC_ISSUE)))
                .isEmpty();
    }

    /** The setting names the stored repository, whose id can be the id of another repository's item. */
    @Test
    void shouldNameOnlyTheItemsOfARepositoryThatATeamHides() {
        var asked = List.of(PLACE, ISSUE_OF_SAME_REPOSITORY, PRIVATE_ELSEWHERE, 999L);
        assertThat(readers.hiddenFromContributions(WORKSPACE, asked)).isEmpty();
        when(settings.findHiddenRepositoryIdsByWorkspace(WORKSPACE)).thenReturn(Set.of(source(PRIVATE), OTHER_PRIVATE));
        assertThat(readers.hiddenFromContributions(WORKSPACE, asked))
                .containsExactlyInAnyOrder(PLACE, ISSUE_OF_SAME_REPOSITORY);
    }

    private static long source(long id) {
        return id + 1_000;
    }

    private static Map.Entry<Long, Stored> repository(long id) {
        return Map.entry(id, new Stored(id, "scm.repository", source(id), null, null));
    }

    private static Map.Entry<Long, Stored> item(long id, String kind, long repository, @Nullable Instant removedAt) {
        return Map.entry(id, new Stored(id, kind, source(id), repository, removedAt));
    }
}
