import { createFileRoute } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { useWorkspaceNotices } from "@/areas/context/connections/hooks/use-workspace-notices";
import { WorkspaceNotices } from "@/areas/context/connections/notices/WorkspaceNotices";
import { SuspendedWorkspaceCard } from "@/areas/organizations/workspaces/admin/settings/SuspendedWorkspaceCard";
import { WorkspaceAutomationAccountsSettings } from "@/areas/organizations/workspaces/admin/settings/WorkspaceAutomationAccountsSettings";
import { WorkspaceDangerZoneSettings } from "@/areas/organizations/workspaces/admin/settings/WorkspaceDangerZoneSettings";
import { WorkspaceHiddenPeopleSettings } from "@/areas/organizations/workspaces/admin/settings/WorkspaceHiddenPeopleSettings";
import { WorkspaceMcpClientGrantsSection } from "@/areas/organizations/workspaces/admin/settings/WorkspaceMcpClientGrantsSection";
import { WorkspacePasskeyPolicySection } from "@/areas/organizations/workspaces/admin/settings/WorkspacePasskeyPolicySection";
import {
	WorkspaceSettingsPage,
	WorkspaceSettingsHeader,
} from "@/areas/organizations/workspaces/admin/settings/WorkspaceSettingsPage";
import { WorkspaceSetupSummary } from "@/areas/organizations/workspaces/admin/settings/WorkspaceSetupSummary";
import { WorkspaceSupportResourcesSection } from "@/areas/organizations/workspaces/admin/settings/WorkspaceSupportResourcesSection";
import { useAutomationAccounts } from "@/areas/organizations/workspaces/hooks/use-automation-accounts";
import { useBoardReviews } from "@/areas/organizations/workspaces/hooks/use-board-reviews";
import { useClosedWorkspaceErasure } from "@/areas/organizations/workspaces/hooks/use-closed-workspace-erasure";
import { useHiddenContributors } from "@/areas/organizations/workspaces/hooks/use-hidden-contributors";
import { useResumeWorkspace } from "@/areas/organizations/workspaces/hooks/use-resume-workspace";
import { useWorkspaceDangerZone } from "@/areas/organizations/workspaces/hooks/use-workspace-danger-zone";
import { useWorkspaceMcpClientGrants } from "@/areas/organizations/workspaces/hooks/use-workspace-mcp-client-grants";
import { useWorkspacePasskeySettings } from "@/areas/organizations/workspaces/hooks/use-workspace-passkey-settings";
import { useWorkspaceSupportResources } from "@/areas/organizations/workspaces/hooks/use-workspace-support-resources";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { memberships as membershipSources } from "@/domain/integrations/tool-navigation";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { hasText } from "@/lib/text";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";

import { MentoringSetup } from "./-MentoringSetup";
import { useWorkspaceSetup } from "./-use-workspace-setup";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/settings")({
	head: workspaceAdminHead(PAGE_LABELS["workspace-settings"]),
	// A write keeps the workspace it was made in: its callbacks, its pending state and an open
	// confirmation do not move to the next workspace.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: AdminSettings,
});

const HEADING_ID = "workspace-settings-heading";

function AdminSettings() {
	const {
		adminWorkspaceSlug,
		administrationWorkspace,
		administrationWorkspaceSlug,
		chromeWorkspace,
	} = useWorkspaceAccess();
	const workspace =
		administrationWorkspaceSlug === undefined ? chromeWorkspace : administrationWorkspace;
	// A suspended workspace answers no settings read, so its page offers only what it can still do.
	if (hasText(adminWorkspaceSlug) && workspace?.status === "SUSPENDED") {
		return (
			<SuspendedSettings
				workspaceSlug={adminWorkspaceSlug}
				workspaceName={workspace.displayName}
				closed={workspace.closingAt != null}
				deleting={workspace.deletionRequestedAt != null}
				eraseAfter={workspace.eraseAfter ?? undefined}
			/>
		);
	}
	return <ActiveSettings />;
}

function SuspendedSettings({
	workspaceSlug,
	workspaceName,
	closed,
	deleting,
	eraseAfter,
}: {
	workspaceSlug: string;
	workspaceName: string;
	closed: boolean;
	deleting: boolean;
	eraseAfter?: Date;
}) {
	const dangerZone = useWorkspaceDangerZone(workspaceSlug);
	const { confirmation: erasureConfirmation, ...erasure } =
		useClosedWorkspaceErasure(workspaceSlug);
	const owner = dangerZone.ownerCheck.status === "known" && dangerZone.ownerCheck.owner;
	const resume = useResumeWorkspace(workspaceSlug, workspaceName);
	return (
		<PageLayout>
			<WorkspaceSettingsHeader headingId={HEADING_ID} />
			<div className="max-w-4xl space-y-8">
				<SuspendedWorkspaceCard
					workspaceName={workspaceName}
					closed={closed}
					deleting={deleting}
					{...resume}
					eraseAfter={eraseAfter}
					erasure={owner ? erasure : undefined}
				/>
				<ConfirmAccessDialog {...erasureConfirmation} />
				{!deleting && <WorkspaceDangerZoneSettings workspaceSlug={workspaceSlug} {...dangerZone} />}
			</div>
		</PageLayout>
	);
}

function ActiveSettings() {
	const routeSlug = Route.useParams().workspaceSlug;
	const notices = useWorkspaceNotices(routeSlug);
	const passkeys = useWorkspacePasskeySettings({ workspaceSlug: routeSlug });
	const mcpClients = useWorkspaceMcpClientGrants({ workspaceSlug: routeSlug });
	const supportResources = useWorkspaceSupportResources({ workspaceSlug: routeSlug });
	const {
		adminWorkspaceSlug: workspaceSlug,
		isLoading: isWorkspaceLoading,
		administrationWorkspace,
		administrationWorkspaceSlug,
		chromeWorkspace,
		error,
		retryPending,
		refetch,
	} = useWorkspaceAccess();
	const workspace =
		administrationWorkspaceSlug === undefined ? chromeWorkspace : administrationWorkspace;
	const boardReviews = useBoardReviews(routeSlug, workspaceSlug);
	const setup = useWorkspaceSetup(workspaceSlug ?? "", { enabled: hasText(workspaceSlug) });
	const dangerZone = useWorkspaceDangerZone(workspaceSlug ?? "");
	const hiddenPeople = useHiddenContributors(workspaceSlug);
	const automationAccounts = useAutomationAccounts(workspaceSlug);

	if (!hasText(workspaceSlug) && !isWorkspaceLoading && error === undefined) {
		return <NoWorkspaceContainer memberships={membershipSources} />;
	}

	let settings: ReactNode;
	if (error !== undefined) {
		settings = (
			<div className="max-w-4xl">
				<QueryErrorAlert
					error={error}
					title="We could not load workspace settings"
					pending={retryPending}
					onRetry={refetch}
				/>
			</div>
		);
	} else if (!hasText(workspaceSlug) || workspace === undefined) {
		settings = <Skeleton className="h-64 max-w-4xl rounded-xl" />;
	} else {
		settings = (
			<WorkspaceSettingsPage
				notices={<WorkspaceNotices workspaceSlug={workspaceSlug} state={notices} />}
				setupSummary={<WorkspaceSetupSummary workspaceSlug={workspaceSlug} state={setup} />}
				mentoring={<MentoringSetup workspaceSlug={workspaceSlug} />}
				supportResources={
					supportResources === undefined ? undefined : (
						<WorkspaceSupportResourcesSection {...supportResources} removedFocusId={HEADING_ID} />
					)
				}
				security={<WorkspacePasskeyPolicySection {...passkeys} />}
				mcpClients={
					mcpClients === undefined ? undefined : <WorkspaceMcpClientGrantsSection {...mcpClients} />
				}
				workspaceSlug={workspaceSlug}
				practicesEnabled={workspace.practicesEnabled}
				boardReviews={boardReviews}
				hiddenPeople={
					<WorkspaceHiddenPeopleSettings workspaceSlug={workspaceSlug} {...hiddenPeople} />
				}
				automationAccounts={<WorkspaceAutomationAccountsSettings {...automationAccounts} />}
				dangerZone={dangerZone}
			/>
		);
	}

	return (
		<PageLayout width="sections">
			<WorkspaceSettingsHeader headingId={HEADING_ID} />
			{settings}
		</PageLayout>
	);
}
