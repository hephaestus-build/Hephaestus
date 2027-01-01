package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.WorkActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores what a {@link GitHubTimeline} says about work that was just stored. An erased person is named nowhere.
 *
 * <p>A request becomes an event when it gets its first date. The webhook and the timeline that a sync reads can date one
 * request differently, so the second of them records nothing. A request that GitHub repeats is a new row without a date.
 */
@Component
public class GitHubTimelineRecorder {

    private final WorkActors actors;
    private final GitHubUserProcessor users;
    private final ApplicationEventPublisher events;

    GitHubTimelineRecorder(WorkActors actors, GitHubUserProcessor users, ApplicationEventPublisher events) {
        this.actors = actors;
        this.users = users;
        this.events = events;
    }

    /** Our id of a person, or GitHub's id of a team. */
    private record Reviewer(boolean team, long id) {}

    private record Request(Instant at, @Nullable Long by) {}

    @Transactional
    public void record(GitHubWork work, GitHubTimeline timeline, ProcessingContext context) {
        long serverId = Objects.requireNonNull(context.serverId());
        // The timeline keeps earlier requests of the same reviewer, oldest first. Only the last one can still stand.
        var requests = new LinkedHashMap<Reviewer, Request>();
        for (var act : timeline.acts()) {
            Long by = stored(act.by(), serverId);
            switch (act) {
                case GitHubTimeline.Closed closed -> {
                    if (by == null) continue;
                    if (work.isPullRequest()) actors.closedPullRequest(work.getId(), closed.at(), by);
                    else actors.closedIssue(work.getId(), closed.at(), by);
                }
                case GitHubTimeline.Requested asked -> {
                    var reviewer = reviewer(asked.person(), asked.teamId(), serverId);
                    if (reviewer != null) requests.put(reviewer, new Request(asked.at(), by));
                }
                case GitHubTimeline.RequestRemoved removed -> {
                    var reviewer = reviewer(removed.person(), removed.teamId(), serverId);
                    if (reviewer != null && work instanceof PullRequest pull)
                        events.publishEvent(new ScmDomainEvent.PullRequestReviewRequestRemoved(
                                GitHubPayloads.pullRequestData(pull),
                                reviewer.team() ? null : reviewer.id(),
                                event(context, by, work, "request_removed", reviewer, removed.at())));
                }
            }
        }
        requests.forEach((reviewer, request) -> requested(work, serverId, reviewer, request, context));
    }

    private void requested(
            GitHubWork work, long serverId, Reviewer reviewer, Request request, ProcessingContext context) {
        boolean first = reviewer.team()
                ? actors.teamUndated(work.getId(), serverId, reviewer.id())
                : actors.personUndated(work.getId(), reviewer.id());
        if (reviewer.team()) actors.requestedTeam(work.getId(), serverId, reviewer.id(), request.at(), request.by());
        else actors.requestedPerson(work.getId(), reviewer.id(), request.at(), request.by());
        if (first && work instanceof PullRequest pull)
            events.publishEvent(new ScmDomainEvent.PullRequestReviewRequested(
                    GitHubPayloads.pullRequestData(pull),
                    reviewer.team() ? null : reviewer.id(),
                    request.at(),
                    event(context, request.by(), work, "review_requested", reviewer, request.at())));
    }

    private static EventContext event(
            ProcessingContext context, @Nullable Long by, GitHubWork work, String name, Reviewer reviewer, Instant at) {
        return context.withActorUserId(by)
                .event()
                .withSourceKey(ScmEventIdentity.request(work.getId(), name, reviewer.team(), reviewer.id(), at));
    }

    private @Nullable Reviewer reviewer(@Nullable GitHubUserDTO person, @Nullable Long team, long serverId) {
        if (team != null) return new Reviewer(true, team);
        Long user = stored(person, serverId);
        return user == null ? null : new Reviewer(false, user);
    }

    private @Nullable Long stored(@Nullable GitHubUserDTO dto, long serverId) {
        ProviderUser user = dto == null ? null : users.findOrCreate(dto, serverId);
        return user == null ? null : user.getId();
    }
}
