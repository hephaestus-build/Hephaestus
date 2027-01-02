package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import java.util.Collection;
import java.util.UUID;
import org.springframework.beans.factory.BeanFactory;
import tools.jackson.databind.node.JsonNodeFactory;

/** How a run of a review opens the item that it reviews. */
public final class RunOpens {
    private RunOpens() {}

    /** The sources that count as read after the run opened the item without a part. */
    public static Collection<SourceKind> sourcesOfItem(
            BeanFactory beans, long workspace, long reader, String item, String version) {
        var answer = beans.getBean(WorkTools.class)
                .pinned(
                        new PinnedSources.Access(
                                workspace, reader, "run", UUID.randomUUID().toString(), 1, "PERSONAL"),
                        UUID.randomUUID(),
                        Long.parseLong(item),
                        new ItemVersion(version, null),
                        "open",
                        JsonNodeFactory.instance.objectNode().put("item", item));
        assertThat(answer.result().path("state").asString()).isEqualTo("opened");
        return answer.sources();
    }
}
