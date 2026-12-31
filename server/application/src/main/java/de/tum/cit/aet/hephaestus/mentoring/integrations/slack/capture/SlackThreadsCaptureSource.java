package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.capture;

import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The Slack threads the developer took part in and can open now, for a Hephaestus turn. The server builds the context of a turn, so this
 * source exists wherever capture runs. {@code SlackThreadProjector} bounds the document.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackThreadsCaptureSource implements ContentSource {

    public static final String OUTPUT_KEY = OUTPUT_PREFIX + "slack_conversations.json";

    private final ThreadProjection projection;
    private final SlackThreadRepository threads;
    private final ObjectMapper objectMapper;
    private final ChannelReaders readers;
    private final TransactionOperations transactions;

    public SlackThreadsCaptureSource(
            ThreadProjection projection,
            SlackThreadRepository threads,
            ObjectMapper objectMapper,
            ChannelReaders readers,
            TransactionOperations transactions) {
        this.projection = projection;
        this.threads = threads;
        this.objectMapper = objectMapper;
        this.readers = readers;
        this.transactions = transactions;
    }

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    public boolean required() {
        return false;
    }

    /** Slack answers between two transactions. The second one checks the stored rows again and reads the words. */
    @Override
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        long workspaceId = request.workspaceId();
        long developer = request.developerId();
        var asked = transactions.execute(status -> projection.participated(workspaceId, developer));
        var open = readers.checkBatch(workspaceId, developer, asked == null ? List.of() : asked);
        transactions.executeWithoutResult(status -> write(
                request, files, open.map(batch -> batch.recheck().keySet()).orElse(Set.of())));
    }

    private void write(ConversationContextRequest request, Map<String, byte[]> files, Set<Long> readable) {
        ObjectNode payload = projection.buildPayload(request.workspaceId(), request.developerId(), readable);
        payload.path("conversations")
                .forEach(thread -> threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                                request.workspaceId(),
                                thread.path("teamId").asString(),
                                thread.path("channel").asString(),
                                thread.path("threadTs").asString())
                        .ifPresent(stored -> request.sources().chatThread(stored.getId(), OUTPUT_KEY)));
        try {
            files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize Slack conversations context", e);
        }
    }
}
