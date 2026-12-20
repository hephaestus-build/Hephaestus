package de.tum.cit.aet.hephaestus.work.agent.context;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/**
 * A person whose work one source holds has not allowed its capture. It names that source, because capture reads one
 * source at a time and the person's refusal covers only the sources that hold their work. The practices that read other
 * sources are still reviewed.
 */
@NamedInterface(name = "evidence-capture", propagate = false)
public final class CaptureConsentRefusedException extends ItemCaptureException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String source;

    public CaptureConsentRefusedException(SourceKind source, ItemCaptureException refusal) {
        super(ItemCaptureCode.CONSENT_WITHHELD, "A person has not allowed the capture of " + source.value(), refusal);
        this.source = source.value();
    }

    /** The source kind whose capture the refusal stopped. */
    public SourceKind source() {
        return new SourceKind(source);
    }
}
