import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useSearchState } from "@/lib/search-params";
import {
	AdminAuthAuditPanel,
	type AdminAuthAuditPanelProps,
} from "@/modules/accounts/audit/AdminAuthAuditPanel";
import { type AuditSearch, auditSearchSchema } from "@/modules/accounts/audit/audit-search";
import { ConfigAuditPanel } from "@/modules/accounts/audit/ConfigAuditPanel";
import { useAuthAuditRead } from "@/modules/accounts/audit/use-auth-audit-read";
import { useAdminConfigAuditRead } from "@/modules/accounts/audit/use-config-audit-read";
import { allWorkspacesOptions } from "@/modules/organizations/workspaces/workspace-cache";
import {
	instanceAdminHead,
	organizationAdminHead,
} from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/audit")({
	head: ({ match }) =>
		(match.context.isOrganizationAdmin ? organizationAdminHead : instanceAdminHead)(
			PAGE_LABELS["instance-audit-log"],
		)(),
	component: AdminAuditPage,
	validateSearch: auditSearchSchema,
});

function AdminAuditPage() {
	const { isOrganizationAdmin } = Route.useRouteContext();
	return isOrganizationAdmin ? <OrganizationAudit /> : <InstanceAudit />;
}

/** An instance admin without the organization role reads the entries of the instance, which name no workspace. */
function InstanceAudit() {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-audit-log"]}
				description="See when recovery paused work on this server. Organization admins see the other entries."
			/>
			<AccessTab
				search={search}
				onSearchChange={(patch) => {
					void setSearch((prev) => ({ ...prev, ...patch }), { replace: true });
				}}
				resolveWorkspaceName={() => undefined}
			/>
		</PageLayout>
	);
}

function OrganizationAudit() {
	const search = Route.useSearch();
	const setSearch = useSearchState();

	const patchSearch = (patch: Partial<AuditSearch>) => {
		void setSearch((prev) => ({ ...prev, ...patch }), { replace: true });
	};

	const workspacesQuery = useQuery(allWorkspacesOptions());
	const workspaceNames = new Map(
		(workspacesQuery.data ?? []).map((w) => [w.id, w.displayName || w.workspaceSlug] as const),
	);
	const resolveWorkspaceName = (id: number) => workspaceNames.get(id);

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-audit-log"]}
				description="Review sign-ins, permission changes, and settings changes in this organization."
			/>

			<Tabs
				className="gap-4"
				value={search.tab}
				onValueChange={(value) => {
					void setSearch((prev) => ({
						// The tab component hands back an untyped value; the schema's `.catch` decides what
						// a stray one becomes.
						tab: auditSearchSchema.shape.tab.parse(value),
						actorId: prev.actorId,
						from: prev.from,
						to: prev.to,
					}));
				}}
			>
				<TabsList aria-label="Change log">
					<TabsTrigger value="signins">Access</TabsTrigger>
					<TabsTrigger value="settings">Settings</TabsTrigger>
				</TabsList>

				<TabsContent value="signins">
					<AccessTab
						search={search}
						onSearchChange={patchSearch}
						resolveWorkspaceName={resolveWorkspaceName}
					/>
				</TabsContent>

				<TabsContent value="settings">
					<SettingsTab
						search={search}
						onSearchChange={patchSearch}
						resolveWorkspaceName={resolveWorkspaceName}
					/>
				</TabsContent>
			</Tabs>
		</PageLayout>
	);
}

type TabProps = Pick<
	AdminAuthAuditPanelProps,
	"search" | "onSearchChange" | "resolveWorkspaceName"
>;

/** A tab reads its own list: only the open tab's panel is mounted, so only it reads. */
function AccessTab(props: TabProps) {
	return <AdminAuthAuditPanel {...props} {...useAuthAuditRead(props.search)} />;
}

function SettingsTab(props: TabProps) {
	return <ConfigAuditPanel {...props} {...useAdminConfigAuditRead(props.search)} showWorkspace />;
}
