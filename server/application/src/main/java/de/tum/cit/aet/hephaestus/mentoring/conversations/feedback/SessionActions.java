package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionActions implements IntegrationActions.Authority {
    private final ItemSends sends;
    private final PointsOnWork points;
    private final OwnerScope owners;
    private final Members members;
    private final ObservedItems items;
    private final FeedbackDecisions decisions;
    private final QuestionMeters questions;

    @Override
    public String name() {
        return "session";
    }

    @Override
    public boolean answering(Source source) {
        long ws = source.owner().workspace();
        return sends.find(ws, source.decision())
                .filter(saved -> source.requireItem().equals(Long.toString(saved.itemId())))
                .flatMap(saved -> sends.hold(ws, saved.itemId(), source.decision()))
                .filter(intent -> intent.state() == Intent.State.SAVED || intent.state() == Intent.State.ATTEMPTING)
                .isPresent();
    }

    @Override
    public Optional<ScopedValue.Carrier> prepare(Source source) {
        long ws = source.owner().workspace();
        if (source.undo()) return Optional.empty();
        return sends.find(ws, source.decision())
                .filter(saved -> saved.kind() == Intent.Kind.TELL)
                .filter(saved -> source.requireItem().equals(Long.toString(saved.itemId())))
                .map(saved -> points.prepare(ws, saved.covers()));
    }

    @Override
    public boolean hold(Source source) {
        long ws = source.owner().workspace();
        sends.holdWorkspace(ws);
        owners.keepWorkspaceJob(ws);
        var saved = sends.find(ws, source.decision()).orElse(null);
        if (saved == null || !source.requireItem().equals(Long.toString(saved.itemId()))) return false;
        long item = saved.itemId();
        if (source.undo()) return sends.hold(ws, item, source.decision()).isPresent();
        if (!items.holdForAction(source.owner(), item)) return false;
        if (saved.kind() == Intent.Kind.TELL
                && points.hold(ws, saved.covers()).refusal().isPresent()) return false;
        var intent = sends.hold(ws, item, source.decision()).orElse(null);
        if (intent == null) return false;
        if (!Sessions.shared(item).equals(intent.by())) {
            var person = Sessions.personOf(ws, intent.by());
            if (person == null
                    || !(members.mayServeHeld(new Members.Work(
                                    ws,
                                    new Members.People(Set.of(person)),
                                    ServingUse.PERSONAL_QUESTION,
                                    source.cause().at()))
                            instanceof ServingAnswer.Go)) return false;
        }
        return sends.attempt(ws, item, source.decision()).go();
    }

    @EventListener
    public void lock(IntegrationActions.Settling event) {
        if (!name().equals(event.authority())) return;
        long workspace = event.workspaceId();
        owners.keepWorkspaceJob(workspace);
        sends.find(workspace, event.decision())
                .ifPresent(send -> sends.hold(workspace, send.itemId(), event.decision()));
    }

    @EventListener
    public void ended(IntegrationActions.Settled event) {
        if (!name().equals(event.authority())) return;
        var ws = event.workspaceId();
        var key = event.decision();
        var saved = sends.find(ws, key).orElse(null);
        if (saved == null) return;
        long item = saved.itemId();
        switch (event.state()) {
            case DONE -> {
                sends.receipt(ws, item, key, event.nativeId().orElse(key), List.of());
                questions.sent(ws, item, key);
            }
            case FAILED -> sends.failed(ws, item, key, event.reason().name());
            case CANCELLED -> sends.notAttempted(ws, item, key, event.reason().name());
            case UNCERTAIN -> sends.uncertain(ws, item, key);
            case ADMITTED, EXECUTING -> throw new IllegalStateException("A pending action has no receipt");
        }
        decisions.work(ws, item);
    }
}
