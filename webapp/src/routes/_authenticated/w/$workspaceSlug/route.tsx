import { hashKey, useQuery } from "@tanstack/react-query";
import { createFileRoute, Outlet, redirect, useMatch } from "@tanstack/react-router";

import type { WorkspaceListItem } from "@/api/types.gen";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { workLink } from "@/app/work/work-link";
import { WORK_ITEM_ID } from "@/areas/context/items/items/work-item-id";
import { SlackEarlierMessagesContainer } from "@/areas/context/items/slack/SlackEarlierMessagesContainer";
import { OwnEvidenceReader } from "@/areas/reviews/runs/use-evidence";
import { EvidenceReaderContext } from "@/domain/evidence/readers";
import { workOptions, WorkOptionsContext } from "@/domain/items/work-options";
import { WorkWorkspace } from "@/domain/items/WorkLink";
import {
	isFirstImport,
	NO_WORKSPACE_TOOLS,
	type WorkspaceTools,
	WorkspaceToolsContext,
} from "@/domain/workspaces/workspace-tools";
import { hasText } from "@/lib/text";
import { hasMinimumWorkspaceRole } from "@/modules/organizations/workspaces/shared/workspace-roles";
import { DetailBoundary } from "@/modules/platform/navigation/shared/DetailBoundary";
import { useAuth } from "@/runtime/auth/AuthContext";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { itemSearch } from "./-detail-address";
import { EmergencyVisitContainer } from "./-EmergencyVisitContainer";
import { OutlineComparisonProvider } from "./-OutlineComparison";
import { reviewDetail, WorkItem } from "./-workspace-details";

import { listToolsOptions } from "@/api/@tanstack/react-query.gen";
import {
	workspaceDetailsOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";

import { defaultWorkspace, useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import {
	memberOnboardingGateOptions,
	onboardingGateApplies,
	resolveWorkspaceMembership,
	workspaceListGateOptions,
} from "@/app/access/workspace-gate";
import { MarkdownWorkLink, ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { noticeCannotOpenWorkspace } from "@/modules/organizations/workspaces/cannot-open-workspace";
import { isAppAdmin, resolveCurrentUser } from "@/runtime/auth/guard";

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
				await context.queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey });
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
			// An outage must never revoke membership, so an unread setup state lets the member in.
			if (!onboardingGateApplies(params.workspaceSlug, location.pathname)) {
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
			return { workspace, administrationWorkspace: undefined };
		}

		if (
			params.workspaceSlug.startsWith("~") &&
			(location.pathname === `/w/${params.workspaceSlug}` ||
				location.pathname === `/w/${params.workspaceSlug}/`)
		) {
			throw redirect({ to: "/w/$workspaceSlug/admin/settings", params, replace: true });
		}
		const adminPath = `/w/${encodeURIComponent(params.workspaceSlug)}/admin`;
		if (
			(location.pathname === adminPath || location.pathname.startsWith(`${adminPath}/`)) &&
			isAppAdmin(await resolveCurrentUser(context.queryClient))
		) {
			// This verifies the target through the server's audited ADMIN elevation, not a membership.
			const administrationWorkspace = await context.queryClient.query({
				...workspaceDetailsOptions(params.workspaceSlug),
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

const NO_HOSTS: readonly string[] = [];

function WorkspaceLayout() {
	const { workspaceSlug } = Route.useParams();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const reader = useAuth().getUserId();
	const { role, error, administrationWorkspace } = useWorkspaceAccess();
	const member =
		workspace !== undefined && reader !== undefined && role !== undefined && error === undefined;
	const tools = useQuery({
		...listToolsOptions({ path: { workspaceSlug } }),
		queryKeyHashFn: (key) => hashKey([key, reader, role]),
		enabled: member,
		gcTime: 0,
		// An import ends without the page being told, so the read that says it runs is read again.
		refetchInterval: ({ state }) =>
			state.data?.some(isFirstImport) === true ? BACKGROUND_POLL_MS : false,
	});
	const toolsRead = retainedRead(tools);
	const workspaceTools: WorkspaceTools = member
		? { tools: toolsRead.data ?? [], state: toolsRead.state }
		: NO_WORKSPACE_TOOLS;
	const settingUp =
		useMatch({
			from: "/_authenticated/w/$workspaceSlug/onboarding",
			shouldThrow: false,
		}) !== undefined;
	return (
		// Model-written links on every page of the workspace may point only to its own hosts.
		<ModelLinkHostsContext value={workspace?.linkHosts ?? NO_HOSTS}>
			<WorkspaceToolsContext value={workspaceTools}>
				<WorkOptionsContext value={member && tools.isSuccess ? workOptions(tools.data) : []}>
					<EvidenceReaderContext
						value={member ? { workspaceSlug, reader, Reader: OwnEvidenceReader } : null}
					>
						<WorkWorkspace value={member ? workspaceSlug : undefined}>
							<MarkdownWorkLink
								value={member ? (href, label) => workLink(workspaceSlug, href, label) : undefined}
							>
								<OutlineComparisonProvider>
									<SlackEarlierMessagesContainer>
										<DetailBoundary
											workspaceSlug={workspaceSlug}
											resolve={(address) => {
												if (!member || settingUp || workspace.status === "SUSPENDED") {
													return;
												}
												const prefix = `/w/${encodeURIComponent(workspaceSlug)}/work/items/`;
												if (address.pathname.startsWith(prefix)) {
													const itemId = address.pathname.slice(prefix.length);
													const search = itemSearch.strict().safeParse(address.search);
													if (!WORK_ITEM_ID.test(itemId) || !search.success) {
														return;
													}
													return {
														title: "Work",
														content: (
															<WorkItem
																workspaceSlug={workspaceSlug}
																itemId={itemId}
																type={search.data.type}
																panel
															/>
														),
													};
												}
												return reviewDetail(
													address,
													workspaceSlug,
													hasMinimumWorkspaceRole(role, "ADMIN"),
												);
											}}
										>
											{administrationWorkspace?.emergencyAccess && (
												<EmergencyVisitContainer
													workspace={administrationWorkspace}
													grant={administrationWorkspace.emergencyAccess}
												/>
											)}
											<Outlet />
										</DetailBoundary>
									</SlackEarlierMessagesContainer>
								</OutlineComparisonProvider>
							</MarkdownWorkLink>
						</WorkWorkspace>
					</EvidenceReaderContext>
				</WorkOptionsContext>
			</WorkspaceToolsContext>
		</ModelLinkHostsContext>
	);
}
