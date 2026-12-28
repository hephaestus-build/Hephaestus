package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor.Words;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;

public record WorkOptionsDTO(List<WorkOptionDTO> kinds) {
    public record WorkOptionDTO(
            String kind,
            IntegrationKind provider,
            WorkNounDTO name,
            WorkNounDTO part,
            List<WorkEventDTO> events,
            List<AboutRole> roles,
            List<CopyCapability> onWork) {}

    public record WorkNounDTO(String one, String many) {
        static WorkNounDTO from(Words words) {
            return new WorkNounDTO(words.one(), words.many());
        }
    }

    public record WorkEventDTO(String key, String label, ItemVersionScheme versionScheme) {}
}
