package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jspecify.annotations.Nullable;

/** The native query supplies the collaborator array. Keep only the distinct subjects for consent. */
@Getter
@Accessors(fluent = true)
public final class OutlineDocumentAccess {
    private final long workspaceId;
    private final long id;
    private final long connectionId;
    private final List<String> subjects;
    private final @Nullable Instant deletedAt;

    public OutlineDocumentAccess(
            long workspaceId,
            long id,
            long connectionId,
            @Nullable String createdBySubject,
            @Nullable String updatedBySubject,
            String[] collaboratorSubjects,
            @Nullable Instant deletedAt) {
        if (workspaceId <= 0 || id <= 0 || connectionId <= 0)
            throw new IllegalArgumentException("Document access requires its exact workspace and source ids");
        this.workspaceId = workspaceId;
        this.id = id;
        this.connectionId = connectionId;
        this.deletedAt = deletedAt;
        var subjects = new LinkedHashSet<String>();
        if (createdBySubject != null && !createdBySubject.isBlank()) subjects.add(createdBySubject);
        if (updatedBySubject != null && !updatedBySubject.isBlank()) subjects.add(updatedBySubject);
        Arrays.stream(collaboratorSubjects)
                .filter(subject -> !subject.isBlank())
                .forEach(subjects::add);
        this.subjects = List.copyOf(subjects);
    }
}
