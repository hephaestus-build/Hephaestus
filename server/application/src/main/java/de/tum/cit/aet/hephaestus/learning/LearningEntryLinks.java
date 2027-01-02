package de.tum.cit.aet.hephaestus.learning;

import java.util.List;
import java.util.Map;
import org.springframework.modulith.NamedInterface;

/** Says what names an entry of Learning outside of Learning. An entry that something names cannot be deleted. */
@NamedInterface(name = "entries", propagate = false)
public interface LearningEntryLinks {
    /** By the id of the entry. An entry that nothing names is missing. The caller has bound the workspace. */
    Map<Long, List<LearningLink>> of(long workspaceId);
}
