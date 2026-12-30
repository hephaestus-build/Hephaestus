import { hashKey, useQuery } from "@tanstack/react-query";
import { createFileRoute, Outlet, redirect, useMatch, useMatches } from "@tanstack/react-router";
import { WORK_ITEM_ID } from "@/areas/work/items/work-item-id";
import { DetailBoundary } from "@/components/patterns/details/DetailBoundary";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { EvidenceReaderContext, OwnEvidenceReader } from "@/hooks/use-evidence";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { hasText } from "@/lib/text";
import { WorkOptionsContext } from "@/lib/work-options";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";
import { OutlineComparisonProvider } from "./-OutlineComparison";
import { personActivityDetail } from "./-PersonActivity";
import { practiceDetail } from "./-PracticeDetail";
import { reviewDetail } from "./-review-detail";
import { WorkItem } from "./-WorkItem";

import { cn } from "cn";
import {
	getPublicActivityOnboardingOptions,
	getWorkOptionsOptions,
	getWorkspaceOptions,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceListItem } from "@/api/types.gen";
import { usePublicActivityOnboarding } from "@/areas/workspaces/hooks/use-public-activity-onboarding";
import { PublicActivityNotice } from "@/areas/workspaces/onboarding/PublicActivityNotice";
import { noticeCannotOpenWorkspace } from "@/areas/workspaces/workspace/cannot-open-workspace";
import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";
import { defaultWorkspace, useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import {
	isAppAdmin,
	memberOnboardingGateOptions,
	onboardingGateApplies,
	resolveCurrentUser,
	resolveWorkspaceMembership,
	workspaceListGateOptions,
} from "@/runtime/auth/guard";

/** Workspace gate: a directory layout, so every route under `w/$workspaceSlug/` inherits it. */
// The gate answers on navigation only. A workspace revoked while a reader sits on one of its pages
// surfaces as the server's own 404s rather than a redirect; recovering mid-session meant carrying
// the old path into another workspace, which is the navigation this route exists to prevent.
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug")({
	// Child guards receive membership or a verified administration target at navigation.
	// Components observe live workspace facts through `useWorkspaceAccess`.
	beforeLoad: async ({ context, params, location, preload }) => {
		let workspaces = await context.queryClient
			.query(workspaceListGateOptions())
			.catch(() => undefined);
		let workspace = workspaces?.find(
			(candidate) => candidate.workspaceSlug === params.workspaceSlug,
		);
		if (workspace?.status === "SUSPENDED") {
			const membership = await resolveWorkspaceMembership(
				context.queryClient,
				params.workspaceSlug,
			);
			if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
				// The list is older than the role: the server lists a suspended workspace only to its admins.
				await context.queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
				workspaces = await context.queryClient
					.query(workspaceListGateOptions())
					.catch(() => undefined);
				workspace = workspaces?.find(
					(candidate) =>
						candidate.workspaceSlug === params.workspaceSlug && candidate.status !== "SUSPENDED",
				);
			}
		}
		const settingsPath = `/w/${encodeURIComponent(params.workspaceSlug)}/admin/settings`;
		// Only an admin finds a suspended workspace, and its settings are the one page it still answers.
		const leaveSuspended = (status: WorkspaceListItem["status"]) => {
			if (status === "SUSPENDED" && location.pathname !== settingsPath) {
				throw redirect({ to: "/w/$workspaceSlug/admin/settings", params, replace: true });
			}
		};
		if (workspace) {
			leaveSuspended(workspace.status);
			if (workspace.status === "SUSPENDED") {
				return { workspace, administrationWorkspace: undefined };
			}
			const settingUp =
				location.pathname === `/w/${encodeURIComponent(params.workspaceSlug)}/onboarding`;
			// The public activity notice renders with the page, so nothing moves down after it loads.
			// An outage only leaves the notice to arrive later, as the member onboarding below does.
			const publicActivity =
				workspace.publishesPublicActivity && !settingUp
					? context.queryClient
							.query({
								...getPublicActivityOnboardingOptions({ path: { slug: params.workspaceSlug } }),
								retry: false,
							})
							.catch(() => undefined)
					: undefined;
			// An outage must never revoke membership, so an unread setup state lets the member in.
			if (!onboardingGateApplies(params.workspaceSlug, location.pathname)) {
				await publicActivity;
				return { workspace, administrationWorkspace: undefined };
			}
			const onboarding = await context.queryClient
				.query(memberOnboardingGateOptions(params.workspaceSlug))
				.catch(() => undefined);
			if (onboarding?.needsSetup === true) {
				throw redirect({
					to: "/w/$workspaceSlug/onboarding",
					params,
					search: { returnTo: location.href },
					replace: true,
				});
			}
			await publicActivity;
			return { workspace, administrationWorkspace: undefined };
		}

		const adminPath = `/w/${encodeURIComponent(params.workspaceSlug)}/admin`;
		if (
			(location.pathname === adminPath || location.pathname.startsWith(`${adminPath}/`)) &&
			isAppAdmin(await resolveCurrentUser(context.queryClient))
		) {
			// This verifies the target through the server's audited ADMIN elevation, not a membership.
			const administrationWorkspace = await context.queryClient.query({
				...getWorkspaceOptions({ path: { workspaceSlug: params.workspaceSlug } }),
				staleTime: 0,
				retry: false,
			});
			leaveSuspended(administrationWorkspace.status);
			return { workspace: undefined, administrationWorkspace };
		}

		// A list that cannot be fetched is not revoked access: keep the route rather than evicting
		// the reader on a network error.
		if (!workspaces) {
			return { workspace: undefined, administrationWorkspace: undefined };
		}

		// The reader followed a link and lands elsewhere, so say so. A preload is no arrival.
		const fallback = defaultWorkspace(
			workspaces.filter((candidate) => candidate.workspaceSlug !== params.workspaceSlug),
		);
		const fallbackSlug = fallback?.workspaceSlug;
		if (!preload) {
			noticeCannotOpenWorkspace(
				params.workspaceSlug,
				hasText(fallbackSlug) ? fallback?.displayName : undefined,
			);
		}
		if (!hasText(fallbackSlug)) {
			throw redirect({ to: "/", replace: true });
		}
		throw redirect({
			to: "/w/$workspaceSlug",
			params: { workspaceSlug: fallbackSlug },
			replace: true,
		});
	},
	component: WorkspaceLayout,
});

/**
 * Where a workspace publishes its activity, a member's pages open with a notice that asks whether
 * they show on it, until they answer. The AI setup comes first: it is a route of its own, which the
 * notice waits out. An instance admin who administers the workspace without a membership has no
 * workspace here, so they do not see it.
 */
const NO_HOSTS: readonly string[] = [];

function WorkspaceLayout() {
	const { workspaceSlug } = Route.useParams();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const reader = useAuth().getUserId();
	const { role, error } = useWorkspaceAccess();
	const member =
		workspace !== undefined && reader !== undefined && role !== undefined && error === undefined;
	const options = useQuery({
		...getWorkOptionsOptions({ path: { workspaceSlug } }),
		queryKeyHashFn: (key) => hashKey([key, reader, role]),
		enabled: member,
		gcTime: 0,
	});
	const settingUp =
		useMatch({
			from: "/_authenticated/w/$workspaceSlug/onboarding",
			shouldThrow: false,
		}) !== undefined;
	// A full-screen page has no page padding, so the notice brings its own.
	const fullscreen = useMatches({
		select: (matches) => matches.some((match) => match.staticData.surface === "fullscreen"),
	});
	const { notice, ...onboarding } = usePublicActivityOnboarding({
		workspaceSlug,
		enabled: workspace?.publishesPublicActivity === true && !settingUp,
	});
	return (
		// Model-written links on every page of the workspace may point only to its own hosts.
		<ModelLinkHostsContext value={workspace?.linkHosts ?? NO_HOSTS}>
			{workspace !== undefined && notice !== undefined && (
				<PublicActivityNotice
					{...notice}
					{...onboarding}
					workspaceName={workspace.displayName}
					className={fullscreen ? cn(PAGE_GUTTERS, "pt-4") : "pb-6 @3xl/surface:pb-8"}
				/>
			)}
			<WorkOptionsContext value={member && options.isSuccess ? options.data.kinds : []}>
				<EvidenceReaderContext
					value={member ? { workspaceSlug, reader, Reader: OwnEvidenceReader } : null}
				>
					<WorkWorkspace value={member ? workspaceSlug : undefined}>
						<OutlineComparisonProvider>
							<DetailBoundary
								workspaceSlug={workspaceSlug}
								resolve={(address) => {
									if (!member || settingUp || workspace.status === "SUSPENDED") {
										return;
									}
									const prefix = `/w/${encodeURIComponent(workspaceSlug)}/work/items/`;
									if (address.pathname.startsWith(prefix)) {
										const itemId = address.pathname.slice(prefix.length);
										if (!WORK_ITEM_ID.test(itemId) || Object.keys(address.search).length > 0) {
											return;
										}
										return {
											title: "Work",
											content: <WorkItem workspaceSlug={workspaceSlug} itemId={itemId} panel />,
										};
									}
									return (
										personActivityDetail(workspace, address) ??
										practiceDetail(address, workspaceSlug, workspace.practicesEnabled) ??
										reviewDetail(address, workspaceSlug, hasMinimumWorkspaceRole(role, "ADMIN"))
									);
								}}
							>
								<Outlet />
							</DetailBoundary>
						</OutlineComparisonProvider>
					</WorkWorkspace>
				</EvidenceReaderContext>
			</WorkOptionsContext>
		</ModelLinkHostsContext>
	);
}
