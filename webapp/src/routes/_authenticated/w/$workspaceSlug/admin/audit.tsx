import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import {
	type ConfigAuditSearch,
	workspaceAuditSearchSchema,
} from "@/areas/platform/audit/admin/audit-search";
import { ConfigAuditPanel } from "@/areas/platform/audit/admin/ConfigAuditPanel";
import { useWorkspaceConfigAuditRead } from "@/areas/platform/audit/hooks/use-config-audit-read";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useSearchState } from "@/lib/search-params";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/audit")({
	head: workspaceAdminHead(PAGE_LABELS["workspace-audit-log"]),
	component: WorkspaceAuditPage,
	validateSearch: workspaceAuditSearchSchema,
});

function WorkspaceAuditPage() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const read = useWorkspaceConfigAuditRead(workspaceSlug, search);

	const patchSearch = (patch: Partial<ConfigAuditSearch>) => {
		void setSearch((prev) => ({ ...prev, ...patch }), { replace: true });
	};

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["workspace-audit-log"]}
				description="A permanent record of who changed workspace settings."
			/>

			<ConfigAuditPanel search={search} onSearchChange={patchSearch} {...read} />
		</PageLayout>
	);
}
