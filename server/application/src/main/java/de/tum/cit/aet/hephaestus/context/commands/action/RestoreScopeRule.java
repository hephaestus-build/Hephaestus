package de.tum.cit.aet.hephaestus.context.commands.action;

import org.jspecify.annotations.Nullable;

/** The restore scope an action kind requires at admission. */
public enum RestoreScopeRule {
    SOURCE_TIME,
    TARGET,
    NOT_NEEDED;

    boolean accepts(@Nullable RestoreScope scope) {
        return switch (this) {
            case SOURCE_TIME -> scope instanceof RestoreScope.SourceTime;
            case TARGET -> scope instanceof RestoreScope.Target;
            case NOT_NEEDED -> scope == RestoreScope.NotNeeded.INSTANCE;
        };
    }
}
