package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineConversation;

/** The reader of Outline for a test of the whole connection, which reads conversations and no parts. */
public final class OutlineReadFixture {
    private OutlineReadFixture() {}

    public static WorkRead<OutlineParts.Scope> of(OutlineConversation conversation) {
        var parts = new OutlineParts(mock(), mock(), mock(), mock(), mock(), mock(), mock());
        return new OutlineRead(conversation, parts, mock());
    }
}
