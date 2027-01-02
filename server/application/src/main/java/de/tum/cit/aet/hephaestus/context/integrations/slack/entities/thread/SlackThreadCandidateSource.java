package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadCandidate;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadCandidateSource;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Only {@link #settledCandidates} spans workspaces; all other reads require an explicit workspace predicate. */
@Service
public class SlackThreadCandidateSource implements ThreadCandidateSource {

    private final SlackThreadRepository threadRepository;
    private final SlackMessageRepository messageRepository;

    public SlackThreadCandidateSource(
            SlackThreadRepository threadRepository, SlackMessageRepository messageRepository) {
        this.threadRepository = threadRepository;
        this.messageRepository = messageRepository;
    }

    @Override
    public List<ThreadCandidate> settledCandidates(int minMessageCount) {
        return threadRepository.findSettledCandidateRows(minMessageCount).stream()
                .map(SlackThreadCandidateSource::toCandidate)
                .toList();
    }

    public Optional<Long> itemId(long workspaceId, long threadId) {
        return threadRepository.itemId(workspaceId, threadId);
    }

    private static ThreadCandidate toCandidate(SlackThreadRepository.SettledCandidateRow row) {
        return new ThreadCandidate(
                row.getWorkspaceId(),
                row.getThreadId(),
                row.getConnectionId(),
                row.getSlackTeamId(),
                row.getSlackChannelId(),
                row.getSlackChannelName(),
                row.getSlackThreadTs(),
                row.getLastTs(),
                row.getLastReviewedTs(),
                Arrays.stream(row.getParticipantAccountIds()).boxed().toList());
    }

    @Override
    public long liveTurnCount(long workspaceId, String teamId, String channelId, String threadTs) {
        return messageRepository.countLiveTurns(workspaceId, teamId, channelId, threadTs);
    }

    @Override
    public long liveTurnCountSince(
            long workspaceId, String teamId, String channelId, String threadTs, @Nullable String watermark) {
        // Slack ts strings sort lexicographically; '' is below any real ts, so a null watermark counts everything.
        String floor = watermark == null ? "" : watermark;
        return messageRepository.countLiveTurnsSince(workspaceId, teamId, channelId, threadTs, floor);
    }

    @Override
    public void markReviewed(long workspaceId, long threadId, String lastTs) {
        threadRepository.advanceReviewWatermark(workspaceId, threadId, lastTs);
    }
}
