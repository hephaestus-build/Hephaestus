package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Optional;

/** Native addresses and references for a repository source. The connection selects the grammar. */
public interface ScmManifest extends IntegrationManifest {
    static Optional<ScmManifest> find(IntegrationManifestRegistry manifests, IntegrationKind kind) {
        return manifests.manifestFor(kind).filter(ScmManifest.class::isInstance).map(ScmManifest.class::cast);
    }

    Optional<WorkAddress> workAddress(Page page);

    String nativeNumber(ItemKind kind, int number);

    default String subject(String path, ItemKind kind, int number) {
        return path + nativeNumber(kind, number);
    }

    default ItemDescriptor.Words teamName() {
        return new ItemDescriptor.Words("team", "teams");
    }

    String repositorySuffix();

    boolean isCommentAnchor(String anchor);

    default boolean supportsPipelines() {
        return false;
    }

    default boolean keepsReviewersListed() {
        return false;
    }

    boolean isReviewAnchor(String fragment);

    String reviewPrefix();

    default Optional<Integer> reviewNumber(String ref) {
        String prefix = reviewPrefix() + "/";
        if (!ref.startsWith(prefix)) return Optional.empty();
        String number = ref.substring(prefix.length());
        return number.matches("[1-9][0-9]{0,8}") ? Optional.of(Integer.parseInt(number)) : Optional.empty();
    }
}
