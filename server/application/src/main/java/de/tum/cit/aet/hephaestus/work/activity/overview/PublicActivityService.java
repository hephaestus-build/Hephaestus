package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO;
import de.tum.cit.aet.hephaestus.workspaces.contract.PublicActivity;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.net.URI;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Publication resolves an active, opted-in workspace and scopes every activity query to it")
class PublicActivityService {
    private final WorkspaceQueries workspaces;
    private final PublicActivity publicActivity;
    private final ActivityPeopleService people;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public PublicActivityDTO page(String slug, ActivityPeopleRangeParams range, Set<String> repositoryKeys) {
        var selected = publishedWorkspace(slug);
        return PublicActivityDTO.from(
                selected.displayName(),
                workspaces.scmProviderType(selected.id()),
                selected.allowSearchEngines(),
                people.publicPeople(selected.id(), range, repositoryKeys, selected.contributorsWithoutAccount()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public Published<PublicActivityPersonDetailDTO> person(
            String slug, String login, ActivityPeopleRangeParams range, Set<String> repositoryKeys) {
        var workspace = publishedWorkspace(slug);
        return new Published<>(
                people.publicPerson(
                        workspace.id(), login, range, repositoryKeys, workspace.contributorsWithoutAccount()),
                workspace.allowSearchEngines());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public Published<CursorPageDTO<PublicActivityWorkDTO>> work(
            String slug,
            String login,
            ActivityPeopleRangeParams range,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page) {
        var workspace = publishedWorkspace(slug);
        return new Published<>(
                people.publicPersonWork(
                        workspace.id(), login, range, repositoryKeys, page, workspace.contributorsWithoutAccount()),
                workspace.allowSearchEngines());
    }

    private PublicActivity.Published publishedWorkspace(String slug) {
        return publicActivity.published(slug).orElseThrow(() -> {
            var exception =
                    new ResponseStatusException(HttpStatus.NOT_FOUND, "This public activity page is not available.");
            exception.getBody().setInstance(URI.create("/public/activity"));
            return exception;
        });
    }

    record Published<T>(T body, boolean allowSearchEngines) {}
}
