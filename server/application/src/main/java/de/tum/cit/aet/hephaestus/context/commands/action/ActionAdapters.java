package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.List;

/**
 * Adapters that exist only at the start of the server, such as the one of each action that an integration declares. A
 * bean of this type adds its adapters to those that are beans themselves ({@link ActionKinds}).
 */
public interface ActionAdapters {
    List<ActionAdapter> adapters();
}
