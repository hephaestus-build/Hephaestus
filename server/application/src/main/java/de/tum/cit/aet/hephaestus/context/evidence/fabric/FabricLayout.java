package de.tum.cit.aet.hephaestus.context.evidence.fabric;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The server-local home of Git mirrors and of the capture spool; neither is durable application state. */
@Component
public class FabricLayout {

    private final Path root;
    private final EvidenceSpool spool;

    public FabricLayout(@Value("${hephaestus.fabric.root:/data/git-repos}") String root) {
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.spool = new EvidenceSpool(this.root);
    }

    public Path root() {
        return root;
    }

    public EvidenceSpool spool() {
        return spool;
    }
}
