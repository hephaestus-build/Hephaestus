package de.tum.cit.aet.hephaestus.work.integrations.github.common;

import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.WorkActors;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Stores what a {@link GitHubTimeline} says about work that was just stored. An erased person is named nowhere. */
@Component
public class GitHubTimelineRecorder {

    private final WorkActors actors;
    private final GitHubUserProcessor users;

    GitHubTimelineRecorder(WorkActors actors, GitHubUserProcessor users) {
        this.actors = actors;
        this.users = users;
    }

    @Transactional
    public void record(GitHubWork work, GitHubTimeline timeline, ProcessingContext context) {
        long providerId = Objects.requireNonNull(context.providerId());
        for (var act : timeline.acts()) {
            Long by = stored(act.by(), providerId);
            switch (act) {
                case GitHubTimeline.Closed closed -> {
                    if (by == null) continue;
                    if (work.isPullRequest()) actors.closedPullRequest(work.getId(), closed.at(), by);
                    else actors.closedIssue(work.getId(), closed.at(), by);
                }
                case GitHubTimeline.Requested asked -> {
                    Long person = stored(asked.person(), providerId);
                    if (person != null) actors.requestedPerson(work.getId(), person, asked.at(), by);
                    if (asked.teamId() != null)
                        actors.requestedTeam(work.getId(), providerId, asked.teamId(), asked.at(), by);
                }
            }
        }
    }

    private @Nullable Long stored(@Nullable GitHubUserDTO dto, long providerId) {
        User user = dto == null ? null : users.findOrCreate(dto, providerId);
        return user == null ? null : user.getId();
    }
}
