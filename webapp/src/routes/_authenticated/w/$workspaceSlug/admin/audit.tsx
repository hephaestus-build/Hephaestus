import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useSearchState } from "@/lib/search-params";
import {
	type ConfigAuditSearch,
	workspaceAuditSearchSchema,
} from "@/modules/accounts/audit/audit-search";
import { configAuditFilters } from "@/modules/accounts/audit/config-audit-filters";
import { ConfigAuditPanel } from "@/modules/accounts/audit/ConfigAuditPanel";
import { useWorkspaceConfigAuditRead } from "@/modules/organizations/workspaces/use-workspace-config-audit-read";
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
	const read = useWorkspaceConfigAuditRead(workspaceSlug, configAuditFilters(search));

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
