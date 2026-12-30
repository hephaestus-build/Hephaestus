package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinkedWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

class ActivityServiceTest extends BaseUnitTest {

    private static final GitProviderRegistry.ActorProfile GITHUB =
            new GitProviderRegistry.ActorProfile(10L, 1L, "GITHUB", "https://github.com", "7", "pat", "Pat", true);
    private static final GitProviderRegistry.ActorProfile GITLAB =
            new GitProviderRegistry.ActorProfile(11L, 2L, "GITLAB", "https://gitlab.com", "7", "pat", "Pat", true);

    @AfterEach
    void clearReader() {
        CurrentScmIdentityHolder.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRequireOneVerifiedActorOnTheSelectedProvider() {
        var registry = mock(GitProviderRegistry.class);
        var scopes = new ActivityScopeResolver(
                registry, mock(WorkspaceProviderAccounts.class), mock(ActivityScmFacts.class));
        var verified = Set.of(10L, 11L);
        CurrentScmIdentityHolder.set(10L, List.of(GITHUB, GITLAB));
        when(registry.actors(verified)).thenReturn(Map.of(10L, GITHUB, 11L, GITLAB));

        assertThat(scopes.ownActor(2L)).isEqualTo(11L);
        assertThatThrownBy(() -> scopes.ownActor(3L)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldKeepMyOutcomeOffAnotherContributorsPageEvenWhenWeBothWorkedOnTheItem() {
        CurrentScmIdentityHolder.set(10L, List.of(GITHUB, GITLAB));
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext("5", new String[0], "fixture"));
        var queries = mock(ActivityQueryRepository.class);
        var people = mock(ActivityPeopleService.class);
        var scopes = mock(ActivityScopeResolver.class);
        var references = mock(ScmReferences.class);
        var items = mock(WorkItemQueryRepository.class);
        var links = mock(ScmLinkedWork.class);
        var outcomes = mock(ActivityOutcomes.class);
        var assembler = new ActivityWorkAssembler(
                items,
                mock(ActivityScmFacts.class),
                references,
                links,
                new ScmLinks(ScmLabelFixtures.manifests()));
        var service = new ActivityService(
                queries,
                references,
                scopes,
                assembler,
                people,
                mock(ActivityPeopleQueryRepository.class),
                outcomes,
                new ActivityService.Snapshot(),
                Clock.systemUTC());

        var selected = new ActivityScope(
                1L, Set.of(), Set.of(), Set.of(new ActivityScope.Import(7, 8, 3, 2, Feature.ALL, false)));
        var filters = mock(ActivityFilters.class);
        when(people.filters(1L)).thenReturn(filters);
        when(people.selected(filters, null, Set.of())).thenReturn(selected);
        var other = new User();
        other.setId(12L);
        when(scopes.member(selected, "pat")).thenReturn(other);
        var sources = mock(ScmReferences.Page.class);
        when(references.page(1L)).thenReturn(sources);
        when(sources.onConnection(8L)).thenReturn(mock(ScmReferences.Page.class));
        var repository = new Repository();
        repository.setId(2L);
        repository.setProviderId(3L);
        var issue = new Issue();
        issue.setId(4L);
        issue.setProviderId(3L);
        issue.setRepository(repository);
        issue.setState(Issue.State.OPEN);
        when(items.findAllByIdIn(Set.of(4L))).thenReturn(List.of(issue));
        var group = mock(ActivityQueryRepository.WorkGroup.class);
        when(group.getId()).thenReturn("work:4");
        when(group.getRepositoryId()).thenReturn(2L);
        when(group.getConnectionId()).thenReturn(8L);
        when(group.getActorIds()).thenReturn("11,12");
        when(queries.findWork(any(), any(), any(), any(), any())).thenReturn(List.of(group));
        when(links.resolve(eq(1L), eq(5L), anyMap())).thenReturn(Map.of(4L, new ScmLinkedWork.Resolved(6L, false)));

        var range = new ActivityPeopleRangeParams("30d", null, null);
        var page = new ActivityWorkFilterParams(null, null, null);
        assertThat(service.personWork(1L, 12L, range, null, Set.of(), page)
                        .content()
                        .getFirst()
                        .outcome())
                .isNull();
        assertThat(service.personWorkList(1L, 12L, range, null, Set.of(), null)
                        .content()
                        .getFirst()
                        .outcome())
                .isNull();
        assertThat(service.work(1L, "pat", null, Set.of(), range, page)
                        .content()
                        .getFirst()
                        .outcome())
                .isNull();
        verifyNoInteractions(outcomes);

        var own = new ActivityOutcomes.ActivityOutcomeDTO(
                UUID.randomUUID(), Instant.EPOCH, List.of(), List.of(), Map.of(), null);
        when(outcomes.forReader(1L, 5L, List.of(6L))).thenReturn(Map.of(6L, own));
        assertThat(service.personWork(1L, 11L, range, null, Set.of(), page)
                        .content()
                        .getFirst()
                        .outcome())
                .isEqualTo(own);
    }
}
