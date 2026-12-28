import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { adminListWorkspacesOptions } from "@/api/@tanstack/react-query.gen";
import {
	AdminAuthAuditPanel,
	type AdminAuthAuditPanelProps,
} from "@/areas/operations/admin/audit/AdminAuthAuditPanel";
import { type AuditSearch, auditSearchSchema } from "@/areas/operations/admin/audit/audit-search";
import { ConfigAuditPanel } from "@/areas/operations/admin/audit/ConfigAuditPanel";
import { useAuthAuditRead } from "@/areas/operations/hooks/use-auth-audit-read";
import { useAdminConfigAuditRead } from "@/areas/operations/hooks/use-config-audit-read";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { Button } from "@/components/ui/button";
import { instanceAdminHead } from "@/lib/page-title";
import { useSearchState } from "@/lib/search-params";

export const Route = createFileRoute("/_authenticated/admin/settings/audit")({
	head: instanceAdminHead(PAGE_LABELS["instance-audit-log"]),
	component: AdminAuditPage,
	validateSearch: auditSearchSchema,
});

function AdminAuditPage() {
	const search = Route.useSearch();
	const setSearch = useSearchState();

	const patchSearch = (patch: Partial<AuditSearch>) => {
		void setSearch((prev) => ({ ...prev, ...patch }), { replace: true });
	};

	const workspacesQuery = useQuery(adminListWorkspacesOptions());
	const workspaceNames = new Map(
		(workspacesQuery.isError ? [] : (workspacesQuery.data ?? [])).map(
			(w) => [w.id, w.displayName || w.workspaceSlug] as const,
		),
	);
	const resolveWorkspaceName = (id: number) => workspaceNames.get(id);

	const Log = search.tab === "settings" ? SettingsLog : AccessLog;
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["instance-audit-log"]} />
			<div className="space-y-4">
				<FilterToggle
					label="Audit log"
					value={search.tab}
					options={[
						{ value: "signins", label: "Access" },
						{ value: "settings", label: "Settings" },
					]}
					onChange={(tab) => {
						void setSearch((prev) => ({
							tab,
							actorId: prev.actorId,
							from: prev.from,
							to: prev.to,
						}));
					}}
				/>
				{search.tab === "settings" && search.workspaceId !== undefined && (
					<div className="flex items-center gap-2 text-sm">
						{resolveWorkspaceName(search.workspaceId) ?? `Workspace #${search.workspaceId}`}
						<Button
							size="sm"
							variant="outline"
							onClick={() => patchSearch({ workspaceId: undefined })}
						>
							All workspaces
						</Button>
					</div>
				)}
				<Log
					search={search}
					onSearchChange={patchSearch}
					resolveWorkspaceName={resolveWorkspaceName}
				/>
			</div>
		</PageLayout>
	);
}

type LogProps = Pick<
	AdminAuthAuditPanelProps,
	"search" | "onSearchChange" | "resolveWorkspaceName"
>;

/** Only the selected log mounts, so it alone reads events and counts. */
function AccessLog(props: LogProps) {
	return <AdminAuthAuditPanel {...props} {...useAuthAuditRead(props.search)} />;
}

function SettingsLog(props: LogProps) {
	return (
		<ConfigAuditPanel
			{...props}
			{...useAdminConfigAuditRead(props.search, props.search.workspaceId)}
			showWorkspace
		/>
	);
}
