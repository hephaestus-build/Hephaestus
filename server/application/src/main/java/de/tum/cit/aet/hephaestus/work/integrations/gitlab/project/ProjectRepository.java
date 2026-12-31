package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** The projects of one GitLab server. {@link ProjectObservationStore} writes them. A caller proves its connection first. */
@WorkspaceAgnostic("Projects are shared by the workspaces of one GitLab server; a caller proves its connection first")
public interface ProjectRepository extends JpaRepository<Project, Long> {
    Optional<Project> findByProviderIdAndNativeId(long providerId, long nativeId);

    List<Project> findAllByProviderIdAndNativeIdIn(long providerId, Collection<Long> nativeIds);

    Optional<Project> findByProviderIdAndPathWithNamespace(long providerId, String pathWithNamespace);

    Optional<Project> findByProviderIdAndPathWithNamespaceIgnoreCase(long providerId, String pathWithNamespace);
}
