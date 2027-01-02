package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.DeliveredAnswers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionAnswers implements DeliveredAnswers {
    private final Optional<PersonalSessionOperations> sessions;
    private final ObjectMapper json;

    @Override
    public Map<String, Answer> read(long workspace, long account, List<String> ids) {
        if (sessions.isEmpty()) return Map.of();
        var messages = new HashMap<String, Answer>();
        for (int start = 0; start < ids.size(); start += 50) {
            var batch = ids.subList(start, Math.min(start + 50, ids.size()));
            var query = json.createObjectNode().put("op", "timeline").put("section", "entries");
            query.set("ids", json.valueToTree(batch));
            var timeline = sessions.orElseThrow().inspect(workspace, account, query);
            for (var row : timeline.required("entries")) {
                var id = row.required("id").asString();
                if (batch.contains(id)
                        && "ANSWER".equals(row.path("kind").asString(""))
                        && "APP".equals(row.path("surface").asString(""))
                        && !row.path("deleted").asBoolean(true)
                        && !row.path("text").asString("").isBlank())
                    messages.put(
                            id,
                            new Answer(
                                    row.required("text").asString(),
                                    Instant.parse(row.required("createdAt").asString())));
            }
        }
        return messages;
    }
}
