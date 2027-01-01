package de.tum.cit.aet.hephaestus.context.commands.integrations.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Allowed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.declared.ToolRefusals;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.CommentText;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.spi.FollowedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import java.time.Clock;
import java.util.Collection;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What the actions of a session on the work of a repository share: who may act where, how a text looks, and what a
 * refusal of the provider means. Each provider adds its calls.
 */
@Component
@RequiredArgsConstructor
public class RepositoryActions {
    private final ActiveConnections connections;
    private final FollowedRepositories repositories;
    private final Clock clock;

    /**
     * The key of an item: the provider's own id of the repository and the number of the work in it. A path can hold the
     * login of a person and changes when the repository moves, so no stored action holds one.
     */
    private static final Pattern ITEM = Pattern.compile("([1-9][0-9]{0,17})#([1-9][0-9]{0,8})");

    private static final String NOT_FOLLOWED = "The workspace does not follow the repository.";

    /** The work of one provider, at the present path of its repository. */
    @FunctionalInterface
    public interface Located<W> {
        W at(ActionPerformer.Target target, String repository, int number);
    }

    @FunctionalInterface
    public interface Write<W> {
        ActionPerformer.Performed write(W work, ActionPerformer.Call call);
    }

    @FunctionalInterface
    public interface Read<W> {
        ActionPerformer.Found read(W work, ActionPerformer.Call call);
    }

    /**
     * The performer of one action.
     *
     * @param tool the tool of the connection
     * @param located makes the work of the provider from the key of the item
     */
    public <W> ActionPerformer performer(IntegrationKind tool, Located<W> located, Write<W> write, Read<W> read) {
        return new ActionPerformer() {
            @Override
            public Allowed allowed(Target target, Account as) {
                return RepositoryActions.this.allowed(tool, target, as);
            }

            @Override
            public Performed perform(Call call) {
                var work = work(call.target());
                if (work.isEmpty()) return new Performed.Refused(NOT_FOLLOWED);
                try {
                    return write.write(work.get(), call);
                } catch (RuntimeException failure) {
                    return ToolRefusals.of(tool, failure, clock);
                }
            }

            @Override
            public Found find(Call call) {
                return work(call.target()).map(work -> read.read(work, call)).orElseGet(Found.Unknown::new);
            }

            private Optional<W> work(Target target) {
                return repository(target)
                        .map(path -> located.at(
                                target,
                                path,
                                Integer.parseInt(
                                        target.item().substring(target.item().indexOf('#') + 1))));
            }
        };
    }

    /** Who may act on the work now, from what Hephaestus stores. */
    Allowed allowed(IntegrationKind tool, Target target, Account as) {
        if (as != Account.APP) return new Allowed.No("Only the app can take the action.");
        if (!ITEM.matcher(target.item()).matches()) return new Allowed.No("The key of the work is not valid.");
        boolean connected = connections
                .findActive(target.workspaceId(), target.connectionId())
                .filter(connection -> connection.kind().equals(tool))
                .isPresent();
        if (!connected) return new Allowed.No("The workspace has no such active connection to this tool.");
        return repository(target).isPresent() ? Allowed.YES : new Allowed.No(NOT_FOLLOWED);
    }

    /** The token of a connection can reach more repositories than the workspace follows through it. */
    private Optional<String> repository(Target target) {
        var key = ITEM.matcher(target.item());
        return key.matches()
                ? repositories.path(target.workspaceId(), target.connectionId(), Long.parseLong(key.group(1)))
                : Optional.empty();
    }

    /**
     * A comment that a session wrote. The text is of a model, so it is posted as every other untrusted text: nothing in
     * it mentions a person, closes an issue or runs a quick action.
     *
     * @param keys the keys of the actions that wrote the comment, oldest first
     * @param provenance the signed record of the text; null when the action has none
     */
    public static String body(String text, Collection<String> keys, @Nullable String provenance) {
        return CommentText.of(text) + "\n\n" + ScmCommentFormatter.DISCLOSURE
                + "\n<sub>This comment is AI-generated and can be inaccurate.</sub>\n"
                + ScmCommentFormatter.provenanceLine(provenance)
                + keys.stream().map(DeliveryKeys::actionMarker).collect(Collectors.joining("\n"));
    }

    /**
     * The body of an edited comment. It keeps the keys, so that a lookup still finds each action that wrote it. Of the
     * signed records it holds only the one of the present text.
     */
    public static String edited(String text, String current, String key, @Nullable String provenance) {
        var keys = DeliveryKeys.trailingWorkMarkers(current).stream()
                .filter(marker -> marker.lane() == null && marker.part().equals(DeliveryKeys.ACTION_PART))
                .map(DeliveryKeys.WorkMarker::key)
                .filter(earlier -> !earlier.equals(key))
                .collect(Collectors.toList());
        keys.add(key);
        return body(text, keys, provenance);
    }

    /** Whether the action with this key wrote the comment. Only a comment of the acting account proves it. */
    public static boolean wrote(String body, String key) {
        return DeliveryKeys.trailingWorkMarkers(body).stream()
                .anyMatch(marker -> marker.lane() == null
                        && marker.part().equals(DeliveryKeys.ACTION_PART)
                        && marker.key().equals(key));
    }
}
