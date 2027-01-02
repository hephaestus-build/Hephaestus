import { useQuery } from "@tanstack/react-query";
import { createFileRoute, useLinkProps, useRouter } from "@tanstack/react-router";
import type { ComponentProps } from "react";
import { z } from "zod";
import { memberships as membershipSources } from "@/domain/integrations/tool-navigation";
import { memberLabels } from "@/domain/items/member-labels";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { queryLoadState } from "@/lib/panel-state";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";

import { listGitHubTeamsOptions } from "@/api/@tanstack/react-query.gen";
import { useWorkspaceAccess, workspaceAdminState } from "@/app/access/use-workspace-access";
import { pageParam, useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { workspaceMemberRows } from "@/modules/organizations/membership/workspace-members";
import { WorkspaceMembersPage } from "@/modules/organizations/membership/WorkspaceMembersPage";
import type { WorkspaceMembersTableView } from "@/modules/organizations/membership/WorkspaceMembersTable";
import { useWorkspaceInvitation } from "@/modules/organizations/workspaces/join/use-workspace-invitation";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { keepSameSubject } from "@/runtime/tanstack-query/keep-same-subject";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { membersRead, viewOf } from "./-members-read";
import { useMemberActions } from "./-use-member-actions";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/members")({
	head: workspaceAdminHead(PAGE_LABELS.members),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	validateSearch: z.object({
		q: z.coerce.string().max(200).optional().catch(undefined),
		team: z.coerce.string().optional().catch(undefined),
		sort: z.enum(["name", "username"]).optional().catch(undefined),
		desc: z
			.union([z.boolean(), z.enum(["true", "false"]).transform((value) => value === "true")])
			.optional()
			.catch(undefined),
		page: z.coerce.number().int().min(0).optional().catch(undefined),
		size: z.coerce
			.number()
			.refine((value) => [10, 20, 30, 40, 50].includes(value))
			.optional()
			.catch(undefined),
	}),
	// The loader reads the validated search from here: parsing the address in the split loader would
	// pull the search schema out of the entry chunk into a chunk of its own.
	beforeLoad: ({ search }) => ({ membersSearch: search }),
	// No loader deps: a search, sort or page change is a search change on this page, which reads the
	// new rows itself and keeps the current ones on screen meanwhile.
	loader: ({ context, params }) => {
		if (!context.workspace && !context.administrationWorkspace) {
			return;
		}
		const view = viewOf(context.membersSearch);
		prefetchPageRead(context.queryClient, membersRead(params.workspaceSlug, view));
		prefetchPageRead(
			context.queryClient,
			listGitHubTeamsOptions({ path: { workspaceSlug: params.workspaceSlug } }),
		);
	},
	component: AdminMembersContainer,
});

/** The view as the URL holds it: a value at its default leaves the address. */
function membersSearch(view: WorkspaceMembersTableView) {
	return {
		q: hasText(view.q) ? view.q : undefined,
		team: view.team === "all" ? undefined : view.team,
		sort: view.sort === "name" ? undefined : view.sort,
		desc: view.desc ? true : undefined,
		page: pageParam(view.page),
		size: view.size === 10 ? undefined : view.size,
	};
}

// Keep the anchor mounted when a step becomes disabled. Only UI SDK knows whether it can navigate.
function MemberPageLink({
	search,
	...props
}: ComponentProps<"a"> & { search: ReturnType<typeof membersSearch> }) {
	const link = useLinkProps({
		...props,
		to: ".",
		search,
		resetScroll: false,
		activeOptions: { exact: true },
	});
	return <a {...(props.href === undefined ? props : link)} />;
}

function AdminMembersContainer() {
	const router = useRouter();
	const search = Route.useSearch();
	const params = Route.useParams();
	const setSearch = useSearchState();
	const access = useWorkspaceAccess();
	const { adminWorkspaceSlug: workspaceSlug, role: readerRole } = access;
	const workspace = useQuery({
		...workspaceDetailsOptions(params.workspaceSlug),
		enabled: hasText(workspaceSlug),
	});
	const hasRoster = workspace.isSuccess ? workspace.data.hasRoster : undefined;
	const view = viewOf(search);
	const destination = (page: number) => ({
		to: "." as const,
		search: membersSearch({ ...view, page: page - 1 }),
	});

	const team = view.team === "all" ? undefined : view.team;
	const membersQueryOptions = membersRead(workspaceSlug ?? "", view);
	const membersQuery = useQuery({
		...membersQueryOptions,
		enabled: hasText(workspaceSlug),
		// A new search, sort or page of the same workspace and team keeps the rows on screen until
		// it answers; another workspace's or team's members never stand in.
		placeholderData: keepSameSubject({ workspaceSlug: workspaceSlug ?? "", team }),
	});
	useQueryReadRefusal(membersQueryOptions.queryKey, membersQuery.isError, membersQuery.error);
	const members = workspaceMemberRows(membersQuery.data?.content ?? []);
	const teamsQueryOptions = listGitHubTeamsOptions({
		path: { workspaceSlug: workspaceSlug ?? "" },
	});
	const teamsQuery = useQuery({
		...teamsQueryOptions,
		enabled: Boolean(workspaceSlug) && (teamsQueryOptions.enabled ?? true),
	});
	useQueryReadRefusal(teamsQueryOptions.queryKey, teamsQuery.isError, teamsQuery.error);

	const invitation = useWorkspaceInvitation(params.workspaceSlug, hasText(workspaceSlug));

	const { controls, dialogs } = useMemberActions({
		visibilityReads: MEMBER_VISIBILITY_READS,
		workspaceSlug,
		readerRole,
		hasRoster,
		members,
	});
	const teams = teamsQuery.isError ? [] : (teamsQuery.data ?? []);

	if (!hasText(workspaceSlug) && !access.isLoading && access.error === undefined) {
		return <NoWorkspaceContainer memberships={membershipSources} />;
	}

	return (
		<>
			<WorkspaceMembersPage
				identityLabels={memberLabels}
				invitation={invitation}
				workspaceSlug={params.workspaceSlug}
				members={members}
				rowCount={membersQuery.data?.totalElements ?? 0}
				teams={teams}
				state={workspaceAdminState(access, queryLoadState(membersQuery))}
				teamsState={queryLoadState(teamsQuery)}
				updating={membersQuery.isPlaceholderData}
				{...controls}
				view={view}
				onViewChange={(patch) => {
					void setSearch(
						(previous) =>
							membersSearch({
								q: "",
								team: "all",
								sort: "name" as const,
								desc: false,
								page: 0,
								size: 10,
								...previous,
								...patch,
							}),
						{ replace: true },
					);
				}}
				pageLinks={{
					getHref: (page) => router.buildLocation(destination(page)).href,
					renderLink: (props, { page }) => (
						<MemberPageLink {...props} search={destination(page).search} />
					),
				}}
			/>
			{dialogs}
		</>
	);
}
