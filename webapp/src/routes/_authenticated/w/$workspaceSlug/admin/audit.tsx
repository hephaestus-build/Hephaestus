import { createFileRoute } from "@tanstack/react-router";
import { ScrollTextIcon } from "lucide-react";

import {
	type ConfigAuditSearch,
	workspaceAuditSearchSchema,
} from "@/areas/operations/admin/audit/audit-search";
import { ConfigAuditPanel } from "@/areas/operations/admin/audit/ConfigAuditPanel";
import { useWorkspaceConfigAuditRead } from "@/areas/operations/hooks/use-config-audit-read";
import { PageBack, workspaceSettingsBackParent } from "@/components/layout/PageBack";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { workspaceAdminHead } from "@/lib/page-title";
import { useSearchState } from "@/lib/search-params";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/audit")({
	head: workspaceAdminHead("Audit log"),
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
				icon={<ScrollTextIcon />}
				title="Audit log"
				description="A permanent record of who changed workspace settings."
			/>

			<ConfigAuditPanel search={search} onSearchChange={patchSearch} {...read} />
		</PageLayout>
	);
}
