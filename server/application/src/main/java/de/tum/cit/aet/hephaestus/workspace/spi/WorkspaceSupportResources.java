package de.tum.cit.aet.hephaestus.workspace.spi;

import org.jspecify.annotations.Nullable;

/** The support resources that apply in a workspace, for a reply that shows them (ADR 0157 decision 12). */
public interface WorkspaceSupportResources {
    /**
     * The workspace's own text, else the instance's: plain text, shown verbatim, whose links the reader follows.
     * {@code null} when neither is set.
     */
    @Nullable
    String effectiveText(long workspaceId);
}
