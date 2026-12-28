package de.tum.cit.aet.hephaestus.work.scm.activity;

import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ActivityScmFactsAdapter implements ActivityScmFacts {
    private final UserRepository users;
    private final ScmMemberRepository members;
    private final OrganizationRepository organizations;
    private final TeamRepository teams;

    @Override
    public Optional<User> user(long userId) {
        return users.findById(userId);
    }

    @Override
    public List<User> users(Collection<Long> userIds) {
        return users.findAllById(userIds);
    }

    @Override
    public User userReference(long userId) {
        return users.getReferenceById(userId);
    }

    @Override
    public Optional<User> member(long workspaceId, String login, long providerId) {
        return members.findMemberByLogin(workspaceId, login, providerId);
    }

    @Override
    public Optional<User> userWithTeams(long userId) {
        return members.withTeams(List.of(userId)).stream().findFirst();
    }

    @Override
    public List<Team> organizationTeams(long organizationId) {
        return organizations
                .findById(organizationId)
                .map(organization ->
                        teams.findAllByOrganizationIdAndProviderId(organizationId, organization.getProviderId()))
                .orElse(List.of());
    }
}
