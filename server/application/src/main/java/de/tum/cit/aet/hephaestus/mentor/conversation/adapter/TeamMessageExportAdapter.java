package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamMessageExportRepository;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Leaving a team does not remove a person's own words from their file. Messages from other members or Hephaestus
 * and erased messages stay out.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamMessageExportAdapter implements MentorContent {
    private final TeamMessageExportRepository messages;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return List.of(new Section(PortableField.TEAM_MESSAGES, mapper.valueToTree(messages(accountId))));
    }

    public List<Message> messages(long accountId) {
        var written = messages.findOwnTeamMessages(accountId);
        var named = workspaces.findAllByIds(written.stream()
                .map(TeamMessageExportRepository.OwnTeamMessage::workspaceId)
                .distinct()
                .toList());
        return written.stream()
                .map(message -> new Message(
                        // A message goes with its workspace, so every one that was read has its workspace.
                        Objects.requireNonNull(named.get(message.workspaceId())).slug(),
                        message.reviewId(),
                        message.text(),
                        message.writtenAt(),
                        message.questionClosure()))
                .toList();
    }

    /**
     * @param reviewId the team review whose discussion holds the message
     * @param questionClosure why the message got no answer, when the upgrade ended its question
     */
    public record Message(
            String workspace, UUID reviewId, String text, Instant writtenAt, @Nullable String questionClosure) {}
}
