import { createFileRoute } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { otherCodeHostWork } from "@/domain/integrations/setup";
import { memberships as membershipSources } from "@/domain/integrations/tool-navigation";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { hasText } from "@/lib/text";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { useModelBindings } from "@/modules/ai/models/assignments/use-model-bindings";
import { WorkspaceAutomationAccountsSettings } from "@/modules/context/access/people/WorkspaceAutomationAccountsSettings";
import { WorkspaceHiddenPeopleSettings } from "@/modules/context/access/people/WorkspaceHiddenPeopleSettings";
import { useWorkspaceNotices } from "@/modules/context/connections/use-workspace-notices";
import { WorkspaceNotices } from "@/modules/context/connections/WorkspaceNotices";
import { useAutomationAccounts } from "@/modules/context/queries/people/use-automation-accounts";
import { useHiddenContributors } from "@/modules/context/queries/people/use-hidden-contributors";
import { MentoringSettingsContainer } from "@/modules/mentoring/conversations/MentoringSettingsContainer";
import { WorkspaceSetupSummary } from "@/modules/organizations/workspaces/setup/WorkspaceSetupSummary";
import { SuspendedWorkspaceCard } from "@/modules/organizations/workspaces/SuspendedWorkspaceCard";
import { useBoardReviews } from "@/modules/organizations/workspaces/use-board-reviews";
import { useClosedWorkspaceErasure } from "@/modules/organizations/workspaces/use-closed-workspace-erasure";
import { useResumeWorkspace } from "@/modules/organizations/workspaces/use-resume-workspace";
import { useWorkspaceDangerZone } from "@/modules/organizations/workspaces/use-workspace-danger-zone";
import { useWorkspaceMcpClientGrants } from "@/modules/organizations/workspaces/use-workspace-mcp-client-grants";
import { useWorkspacePasskeySettings } from "@/modules/organizations/workspaces/use-workspace-passkey-settings";
import { useWorkspaceSupportResources } from "@/modules/organizations/workspaces/use-workspace-support-resources";
import { WorkspaceDangerZoneSettings } from "@/modules/organizations/workspaces/WorkspaceDangerZoneSettings";
import { WorkspaceMcpClientGrantsSection } from "@/modules/organizations/workspaces/WorkspaceMcpClientGrantsSection";
import { WorkspacePasskeyPolicySection } from "@/modules/organizations/workspaces/WorkspacePasskeyPolicySection";
import {
	WorkspaceSettingsPage,
	WorkspaceSettingsHeader,
} from "@/modules/organizations/workspaces/WorkspaceSettingsPage";
import { WorkspaceSupportResourcesSection } from "@/modules/organizations/workspaces/WorkspaceSupportResourcesSection";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";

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
	const { signInRequest: deletionSignIn, ...dangerZone } = useWorkspaceDangerZone(workspaceSlug);
	const { signInRequest: erasureSignIn, ...erasure } = useClosedWorkspaceErasure(workspaceSlug);
	const owner = dangerZone.ownerCheck.status === "known" && dangerZone.ownerCheck.owner;
	const resume = useResumeWorkspace(workspaceSlug, workspaceName);
	return (
		<PageLayout>
			<WorkspaceSettingsHeader headingId={HEADING_ID} />
			<div className="max-w-4xl space-y-8">
				<SuspendedWorkspaceCard
					workspaceName={workspaceName}
					closed={closed}
					erasedWork={otherCodeHostWork()}
					deleting={deleting}
					{...resume}
					eraseAfter={eraseAfter}
					erasure={owner ? erasure : undefined}
				/>
				<RecentSignInContainer {...erasureSignIn} />
				<RecentSignInContainer {...deletionSignIn} />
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
	const enabled = hasText(workspaceSlug);
	const bindings = useModelBindings(workspaceSlug ?? "", enabled);
	const setup = useWorkspaceSetup(workspaceSlug ?? "", bindings, { enabled });
	const { signInRequest: deletionSignIn, ...dangerZone } = useWorkspaceDangerZone(
		workspaceSlug ?? "",
	);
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
				mentoring={<MentoringSettingsContainer workspaceSlug={workspaceSlug} />}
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
			<RecentSignInContainer {...deletionSignIn} />
		</PageLayout>
	);
}
