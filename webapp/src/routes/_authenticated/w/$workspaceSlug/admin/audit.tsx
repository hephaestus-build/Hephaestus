import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	type ConfigAuditSearch,
	workspaceAuditSearchSchema,
} from "@/areas/operations/admin/audit/audit-search";
import { ConfigAuditPanel } from "@/areas/operations/admin/audit/ConfigAuditPanel";
import { useWorkspaceConfigAuditRead } from "@/areas/operations/hooks/use-config-audit-read";
import { PageBack, workspaceSettingsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { workspaceAdminHead } from "@/lib/page-title";
import { useSearchState } from "@/lib/search-params";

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
				back={<PageBack parent={workspaceSettingsBackParent(workspaceSlug)} />}
				title={PAGE_LABELS["workspace-audit-log"]}
				description="A permanent record of who changed workspace settings."
			/>

			<ConfigAuditPanel search={search} onSearchChange={patchSearch} {...read} />
		</PageLayout>
	);
}
