import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import { getWorkspaceConfigAuditEventOptions } from "@/api/@tanstack/react-query.gen";
import {
	type ConfigAuditSearch,
	workspaceAuditEntrySearchSchema,
} from "@/areas/operations/admin/audit/audit-search";
import { ConfigAuditDetailSheet } from "@/areas/operations/admin/audit/ConfigAuditDetailSheet";
import { ConfigAuditPanel } from "@/areas/operations/admin/audit/ConfigAuditPanel";
import { useWorkspaceConfigAuditRead } from "@/areas/operations/hooks/use-config-audit-read";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { workspaceAdminHead } from "@/lib/page-title";
import { useSearchState } from "@/lib/search-params";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/settings/audit")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead(PAGE_LABELS["workspace-audit-log"]),
	component: WorkspaceAuditPage,
	validateSearch: workspaceAuditEntrySearchSchema,
});

function WorkspaceAuditPage() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const href = Route.useNavigate();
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

			<ConfigAuditPanel
				search={search}
				onSearchChange={patchSearch}
				shareAddress={(id) =>
					new URL(
						`/w/${encodeURIComponent(workspaceSlug)}/settings/audit?entry=${id}`,
						window.location.origin,
					).href
				}
				{...read}
			/>
			{search.entry !== undefined && (
				<LinkedEntry
					workspaceSlug={workspaceSlug}
					id={search.entry}
					onClose={() => {
						void href({ search: (previous) => ({ ...previous, entry: undefined }), replace: true });
					}}
				/>
			)}
		</PageLayout>
	);
}

function LinkedEntry({
	workspaceSlug,
	id,
	onClose,
}: {
	workspaceSlug: string;
	id: number;
	onClose: () => void;
}) {
	const entry = useQuery(getWorkspaceConfigAuditEventOptions({ path: { workspaceSlug, id } }));
	if (entry.isError) {
		return (
			<QueryErrorAlert
				title="We could not load the audit entry"
				error={entry.error}
				onRetry={() => {
					void entry.refetch();
				}}
				pending={entry.isFetching}
			/>
		);
	}
	if (entry.data === undefined) {
		return <p role="status">Loading audit entry…</p>;
	}
	return (
		<ConfigAuditDetailSheet
			entry={entry.data}
			open
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		/>
	);
}
