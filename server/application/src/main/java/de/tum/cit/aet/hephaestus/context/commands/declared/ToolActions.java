package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.List;

/**
 * The actions of one tool. Each integration has one bean, in its own folder, and that bean is the only place that names
 * the actions of the tool. A tool in which Hephaestus does nothing has no bean.
 */
public interface ToolActions {
    IntegrationKind tool();

    /** Every action of the tool, each name once. */
    List<ActionDeclaration> actions();
}
