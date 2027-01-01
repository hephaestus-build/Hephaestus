package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Registration exposes bindings. Content is queried only by Work. */
public final class Notebook {
    private Notebook() {}

    public record Address(String item, Optional<String> thread) implements ActionHandler.Target {}

    public record ServerInfo(String version, boolean canListNotes) {}

    public static final Read<String, ServerInfo> SERVER = new Read<>("serverInfo");

    public record Visibility(long workspaceId, long connectionId, long accountId, String subject, boolean allowed)
            implements AccessRule.AccessParameters {}

    public static final Read<SyncRun.FullPageRequest, SyncRun.Page<List<Note>>> LIST = Notes.LIST;
    public static final SyncRun.Family<Note> NOTES = Notes.family(List.of("first", "second"));
    public static final Read<String, SyncRun.Answer<Note>> GET = Notes.GET;
    public static final Events.HmacSha256 WEBHOOK = new Events.HmacSha256("Notebook-Signature", "Notebook-Delivery");
    public static final List<Act<?>> ACTIONS = List.of(
            new Act<>(
                    Operation.REACT,
                    Star.BINDING,
                    Set.of(Star.PUT),
                    Set.of(Star.DELETE),
                    new Usage<>(
                            "Star this note.",
                            (input, seen) -> new Address(
                                    input.address().item(), input.address().thread()))),
            new Act<>(
                    Operation.RESOLVE,
                    Archive.BINDING,
                    Set.of(Archive.ARCHIVE),
                    Set.of(),
                    new Usage<>(
                            "Archive this note.",
                            (input, seen) -> new Address(
                                    input.address().item(), input.address().thread()))));
}
