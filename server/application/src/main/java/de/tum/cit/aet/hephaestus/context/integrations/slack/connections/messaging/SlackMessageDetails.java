package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** The current details of one Slack message. The Slack SDK also returns people and URLs. Never copy them. */
public record SlackMessageDetails(Map<String, Integer> reactions, Map<String, File> files) {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_+:-]{1,80}");
    private static final Pattern FILE_ID = Pattern.compile("F[A-Z0-9]{1,31}");
    private static final Pattern TYPE = Pattern.compile("[a-zA-Z0-9_.+-]{1,32}");

    public record File(String type, long bytes, @Nullable String name) {}

    private static @Nullable String filename(@Nullable String value) {
        if (value == null
                || value.isBlank()
                || value.length() > 255
                || value.contains("/")
                || value.contains("\\")
                || value.codePoints()
                        .anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT))
            return null;
        return EvidenceReader.plain(value);
    }

    public SlackMessageDetails {
        reactions = Map.copyOf(reactions);
        files = Map.copyOf(files);
    }

    public record Scopes(boolean reactions, boolean files) {
        public static Scopes reported(@Nullable Map<String, List<String>> headers) {
            if (headers == null) return new Scopes(false, false);
            var values = headers.entrySet().stream()
                    .filter(row -> row.getKey().equalsIgnoreCase("X-OAuth-Scopes"))
                    .flatMap(row -> row.getValue().stream())
                    .toList();
            if (values.size() != 1) return new Scopes(false, false);
            var scopes = Arrays.stream(values.getFirst().split(","))
                    .map(String::strip)
                    .toList();
            return new Scopes(scopes.contains("reactions:read"), scopes.contains("files:read"));
        }
    }

    public static @Nullable SlackMessageDetails observed(Message message, String team, String channel, Scopes scopes) {
        if (message.getBotId() != null
                || message.getUser() == null
                || message.getUser().isBlank()
                || message.getText() == null
                || message.getText().isBlank()
                || (message.getChannel() != null && !channel.equals(message.getChannel()))) return null;
        var reactions = new TreeMap<String, Integer>();
        if (scopes.reactions()
                && message.getReactions() != null
                && message.getReactions().size() <= 50) {
            for (var reaction : message.getReactions()) {
                if (reaction == null
                        || reaction.getName() == null
                        || !NAME.matcher(reaction.getName()).matches()
                        || reaction.getCount() == null
                        || reaction.getCount() <= 0
                        || reactions.putIfAbsent(reaction.getName(), reaction.getCount()) != null) return null;
            }
        }
        var files = new TreeMap<String, File>();
        if (scopes.files() && message.getFiles() != null && message.getFiles().size() <= 20) {
            var ids = new HashSet<String>();
            for (var file : message.getFiles()) {
                // A reference must identify one source, even if a duplicate is hidden from the channel.
                if (file != null && file.getId() != null && !ids.add(file.getId())) return null;
                // A bot's ability to see a file does not establish a share with this channel or its reader.
                if (file == null
                        || file.getId() == null
                        || !FILE_ID.matcher(file.getId()).matches()
                        || !"visible".equals(file.getFileAccess())
                        || !"hosted".equals(file.getMode())
                        || file.isExternal()
                        || !team.equals(file.getUserTeam())
                        || !message.getUser().equals(file.getUser())
                        || !((file.getChannels() != null && file.getChannels().contains(channel))
                                || (file.getGroups() != null && file.getGroups().contains(channel)))
                        || file.getSize() == null
                        || file.getSize() < 0
                        || file.getFiletype() == null
                        || !TYPE.matcher(file.getFiletype()).matches()) continue;
                files.put(file.getId(), new File(file.getFiletype(), file.getSize(), filename(file.getName())));
            }
        }
        return reactions.isEmpty() && files.isEmpty() ? null : new SlackMessageDetails(reactions, files);
    }
}
