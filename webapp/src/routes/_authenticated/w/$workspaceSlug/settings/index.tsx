import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import type { ReactNode } from "react";
import type { WorkspaceListItem } from "@/api/types.gen";
import { WorkspaceOnboardingSettingsPage } from "@/areas/workspaces/admin/onboarding/WorkspaceOnboardingSettingsPage";
import { WorkspaceNameSettings } from "@/areas/workspaces/admin/settings/WorkspaceNameSettings";
import { WorkspaceSuspendSettings } from "@/areas/workspaces/admin/settings/WorkspaceSuspendSettings";
import { useWorkspaceFirstVisit } from "@/areas/workspaces/hooks/use-workspace-first-visit";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";

import {
	getMemberOnboardingOptions,
	getWorkspaceOptions,
	getWorkspaceQueryKey,
	listWorkspaceNoticesOptions,
	listWorkspacesQueryKey,
	updateStatusMutation,
	updateWorkspaceNameMutation,
} from "@/api/@tanstack/react-query.gen";
import { workspaceSetupPreferenceKey } from "@/areas/workspaces/admin/overview/workspace-setup-preference";
import { SuspendedWorkspaceCard } from "@/areas/workspaces/admin/settings/SuspendedWorkspaceCard";
import { WorkspaceDangerZoneSettings } from "@/areas/workspaces/admin/settings/WorkspaceDangerZoneSettings";
import {
	WorkspaceSettingsPage,
	WorkspaceSettingsHeader,
} from "@/areas/workspaces/admin/settings/WorkspaceSettingsPage";
import { WorkspaceSetupLinks } from "@/areas/workspaces/admin/settings/WorkspaceSetupLinks";
import { WorkspaceSupportResourcesSection } from "@/areas/workspaces/admin/settings/WorkspaceSupportResourcesSection";
import { useClosedWorkspaceErasure } from "@/areas/workspaces/hooks/use-closed-workspace-erasure";
import { useShowGetStarted } from "@/areas/workspaces/hooks/use-show-get-started";
import { useWorkspaceDangerZone } from "@/areas/workspaces/hooks/use-workspace-danger-zone";
import { useWorkspacePublicActivity } from "@/areas/workspaces/hooks/use-workspace-public-activity";
import { useWorkspaceSetup } from "@/areas/workspaces/hooks/use-workspace-setup";
import { useWorkspaceSupportResources } from "@/areas/workspaces/hooks/use-workspace-support-resources";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { useSectionOpen } from "@/components/patterns/page/section-folds";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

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
import { useAuth } from "@/runtime/auth/AuthContext";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/settings/")({
	staticData: { workspaceAccess: { ...workspaceAdminAccess, suspended: true } },
	beforeLoad: requireWorkspaceAdmin,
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
	const queryClient = useQueryClient();
	const rename = useMutation({
		...updateWorkspaceNameMutation(),
		onSuccess: async (workspace, { path }) => {
			queryClient.setQueryData(getWorkspaceQueryKey({ path }), workspace);
			queryClient.setQueryData<WorkspaceListItem[]>(listWorkspacesQueryKey(), (workspaces) =>
				workspaces?.map((item) =>
					item.workspaceSlug === path.workspaceSlug
						? { ...item, displayName: workspace.displayName }
						: item,
				),
			);
			toast.success("Workspace name saved");
			await queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
		},
	});
	const suspend = useMutation({
		...updateStatusMutation(),
		onSuccess: async () => {
			toast.success("Workspace suspended");
			await queryClient.invalidateQueries();
		},
	});
	const routeSlug = Route.useParams().workspaceSlug;
	const workspaceDetails = useQuery(getWorkspaceOptions({ path: { workspaceSlug: routeSlug } }));
	const saveBoardReviews = useUpdateWorkspaceFeatures(routeSlug, {
		success: "Board reviews setting saved.",
		error: "We could not save the board reviews setting.",
	});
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
	const dangerZone = useWorkspaceDangerZone(workspaceSlug ?? "");
	const firstVisit = useWorkspaceFirstVisit(
		routeSlug,
		dangerZone.ownerCheck.status === "known" && dangerZone.ownerCheck.owner,
	);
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
				name={
					<WorkspaceNameSettings
						key={workspace.displayName}
						displayName={workspace.displayName}
						pending={rename.isPending}
						error={rename.error ?? undefined}
						onSave={(displayName) =>
							rename.mutate({ path: { workspaceSlug }, body: { displayName } })
						}
					/>
				}
				firstVisit={
					<WorkspaceOnboardingSettingsPage
						workspaceSlug={workspaceSlug}
						state={firstVisit}
						embedded
					/>
				}
				showSetup={
					<SettingsSetupLinks
						workspaceSlug={workspaceSlug}
						member={administrationWorkspaceSlug === undefined}
					/>
				}
				supportResources={
					supportResources === undefined ? undefined : (
						<WorkspaceSupportResourcesSection {...supportResources} removedFocusId={HEADING_ID} />
					)
				}
				workspaceSlug={workspaceSlug}
				provider={workspace.providerType}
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

				suspend={
					<WorkspaceSuspendSettings
						workspaceName={workspace.displayName}
						pending={suspend.isPending}
						error={suspend.error ?? undefined}
						onSuspend={() => {
							suspend.mutate({ path: { workspaceSlug }, body: { status: "SUSPENDED" } });
						}}
					/>
				}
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

function SettingsSetupLinks({ workspaceSlug, member }: { workspaceSlug: string; member: boolean }) {
	const path = { workspaceSlug };
	const setup = useWorkspaceSetup(workspaceSlug);
	const noticesOptions = listWorkspaceNoticesOptions({ path });
	const notices = useQuery(noticesOptions);
	useQueryReadRefusal(noticesOptions.queryKey, notices.isError, notices.error);
	const onboarding = useQuery({ ...getMemberOnboardingOptions({ path }), enabled: member });
	const { show, showing } = useShowGetStarted(workspaceSlug);
	const { getUserId } = useAuth();
	const [overviewSetupOpen, setOverviewSetupOpen] = useSectionOpen(
		workspaceSetupPreferenceKey(getUserId(), workspaceSlug),
	);
	const getStartedHidden = member && onboarding.data?.getStartedHidden === true;
	const showAgain = () => {
		setOverviewSetupOpen(true);
		if (getStartedHidden) {
			show();
		}
	};

	return (
		<WorkspaceSetupLinks
			workspaceSlug={workspaceSlug}
			setup={setup}
			notices={panelState(notices, (data) => ({
				status: "ready" as const,
				open: data.filter((notice) => notice.closedAt === undefined).length,
			}))}
			showAgain={
				!overviewSetupOpen || getStartedHidden ? { onShow: showAgain, pending: showing } : undefined
			}
		/>
	);
}
