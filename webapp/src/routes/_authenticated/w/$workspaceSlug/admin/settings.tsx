import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { useWorkspaceMcpClientGrants } from "@/areas/workspaces/hooks/use-workspace-mcp-client-grants";
import { useWorkspacePasskeySettings } from "@/areas/workspaces/hooks/use-workspace-passkey-settings";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	getMemberOnboardingOptions,
	getWorkspaceOptions,
	listWorkspaceNoticesOptions,
	updateStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceNotices } from "@/areas/delivery/notices/WorkspaceNotices";
import { SuspendedWorkspaceCard } from "@/areas/workspaces/admin/settings/SuspendedWorkspaceCard";
import { WorkspaceDangerZoneSettings } from "@/areas/workspaces/admin/settings/WorkspaceDangerZoneSettings";
import { WorkspaceMcpClientGrantsSection } from "@/areas/workspaces/admin/settings/WorkspaceMcpClientGrantsSection";
import { WorkspacePasskeyPolicySection } from "@/areas/workspaces/admin/settings/WorkspacePasskeyPolicySection";
import {
	WorkspaceSettingsPage,
	WorkspaceSettingsHeader,
} from "@/areas/workspaces/admin/settings/WorkspaceSettingsPage";
import { WorkspaceSupportResourcesSection } from "@/areas/workspaces/admin/settings/WorkspaceSupportResourcesSection";
import { useClosedWorkspaceErasure } from "@/areas/workspaces/hooks/use-closed-workspace-erasure";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useWorkspaceDangerZone } from "@/areas/workspaces/hooks/use-workspace-danger-zone";
import { useWorkspacePublicActivity } from "@/areas/workspaces/hooks/use-workspace-public-activity";
import { useWorkspaceSupportResources } from "@/areas/workspaces/hooks/use-workspace-support-resources";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Skeleton } from "@/components/ui/skeleton";
import { useUpdateWorkspaceFeatures } from "@/hooks/use-update-workspace-features";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toScmProviderType } from "@/lib/provider/provider-terms";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/settings")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true, suspended: true } },
	head: workspaceAdminHead(PAGE_LABELS["workspace-settings"]),
	// A write keeps the workspace it was made in: its callbacks, its pending state and an open
	// confirmation do not move to the next workspace.
	remountDeps: ({ params }) => params.workspaceSlug,
	component: AdminSettings,
});

const HEADING_ID = "workspace-settings-heading";

function ConnectionNotices({ workspaceSlug }: { workspaceSlug: string }) {
	const query = useQuery(listWorkspaceNoticesOptions({ path: { workspaceSlug } }));
	const state = panelState(query, (notices) => ({ status: "ready" as const, notices }));
	return <WorkspaceNotices workspaceSlug={workspaceSlug} state={state} />;
}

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
	const queryClient = useQueryClient();
	const dangerZone = useWorkspaceDangerZone(workspaceSlug);
	const { confirmation: erasureConfirmation, ...erasure } =
		useClosedWorkspaceErasure(workspaceSlug);
	const owner = dangerZone.ownerCheck.status === "known" && dangerZone.ownerCheck.owner;
	const resume = useMutation({
		...updateStatusMutation(),
		onSuccess: async () => {
			toast.success(`${workspaceName} is active again`);
			// Every read of the workspace failed while it was suspended, the app chrome's included.
			await queryClient.invalidateQueries();
		},
	});
	return (
		<PageLayout>
			<WorkspaceSettingsHeader headingId={HEADING_ID} />
			<div className="max-w-4xl space-y-8">
				<SuspendedWorkspaceCard
					workspaceName={workspaceName}
					closed={closed}
					deleting={deleting}
					resuming={resume.isPending}
					resumeError={resume.error == null ? undefined : problemDetailOf(resume.error)}
					onResume={() => {
						resume.mutate({ path: { workspaceSlug }, body: { status: "ACTIVE" } });
					}}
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

	const workspaceDetails = useQuery(getWorkspaceOptions({ path: { workspaceSlug: routeSlug } }));
	const saveBoardReviews = useUpdateWorkspaceFeatures(routeSlug, {
		success: "Board reviews setting saved.",
		error: "We could not save the board reviews setting.",
	});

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
	const onboarding = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug: routeSlug } }),
		enabled: administrationWorkspaceSlug === undefined,
	});
	const { show } = useGetStartedHidden(routeSlug);
	const dangerZone = useWorkspaceDangerZone(workspaceSlug ?? "");
	const { hiddenPeople, ...publicActivity } = useWorkspacePublicActivity({
		workspaceSlug,
		live:
			administrationWorkspaceSlug === undefined
				? chromeWorkspace?.publishesPublicActivity
				: undefined,
		workspaceStatus: administrationWorkspace?.status,
	});

	if (!hasText(workspaceSlug) && !isWorkspaceLoading && error === undefined) {
		return <NoWorkspaceContainer />;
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
				connectionNotices={<ConnectionNotices workspaceSlug={workspaceSlug} />}
				showSetup={
					onboarding.data?.getStartedHidden === true && (
						<Button variant="outline" size="sm" onClick={show}>
							Show Get started again
						</Button>
					)
				}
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
				boardReviews={panelState(workspaceDetails, ({ boardReviewsEnabled }) => ({
					status: "ready" as const,
					enabled: boardReviewsEnabled,
					pending: saveBoardReviews.isPending,
					onChange: (enabled) =>
						saveBoardReviews.mutate({
							path: { workspaceSlug },
							body: { boardReviewsEnabled: enabled },
						}),
				}))}
				publicActivity={{
					workspaceName: workspace.displayName,
					providerType: toScmProviderType(workspace.providerType),
					address: workspace.workspaceAddress,
					...publicActivity,
				}}
				hiddenPeople={hiddenPeople}
				dangerZone={dangerZone}
			/>
		);
	}

	return (
		<PageLayout>
			<WorkspaceSettingsHeader headingId={HEADING_ID} />
			{settings}
		</PageLayout>
	);
}
