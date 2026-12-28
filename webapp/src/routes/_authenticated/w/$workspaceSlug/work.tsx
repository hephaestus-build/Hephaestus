import type { QueryClient } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";

import { getOpenWorkOptions, getOwnActivityOptions } from "@/api/@tanstack/react-query.gen";
import type { WorkspaceListItem } from "@/api/types.gen";
import { periodFromSearch, periodQuery } from "@/areas/work/activity/activity-period";
import {
	PERIOD_SEARCH_KEYS,
	WORK_SEARCH_DEFAULTS,
	type WorkSearch,
	workSearchSchema,
} from "@/areas/work/activity/activity-search";
import { TabView } from "@/components/patterns/page/TabView";
import { workspaceIdentity } from "@/lib/account-name";
import type { PageView } from "@/lib/commands/navigation-entry";
import { resolvePageView } from "@/lib/commands/page-view";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageTitle } from "@/lib/page-title";
import { carriedSearchParams } from "@/lib/search-params";

import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

import { workTabs } from "./-work-tabs";

/** Work that waits for them now counts as their own, also with nothing done in the period. */
async function hasOpenWork(
	queryClient: QueryClient,
	workspaceSlug: string,
	workspace: WorkspaceListItem | undefined,
) {
	const { account } = await queryClient.query(workspaceMembershipQueryOptions(workspaceSlug));
	const login = workspaceIdentity(account, workspace?.providerType)?.login;
	if (login === undefined) {
		return false;
	}
	const openWork = await queryClient.query({
		...getOpenWorkOptions({ path: { workspaceSlug } }),
		retry: false,
	});
	return Object.values(openWork).some(({ content }) => content.length > 0);
}

/** Behind an import of its own, because what both tabs share would otherwise load with every page. */
async function loadTab(view: PageView) {
	const code = await import("./-work-tabs");
	await code.workTabs[view].preload();
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/work")({
	component: Work,
	staticData: { loadTab },
	validateSearch: workSearchSchema,
	search: {
		// The team and the repositories are this workspace's; only the period carries over.
		middlewares: carriedSearchParams<WorkSearch>(PERIOD_SEARCH_KEYS, WORK_SEARCH_DEFAULTS),
	},
	beforeLoad: async ({ context, params, search, location }) => {
		if (search.view !== undefined) {
			return;
		}
		const view = await resolvePageView({
			workspaceSlug: params.workspaceSlug,
			entry: "activity",
			detail: search.detail,
			hasOwn: async () => {
				const { counts } = await context.queryClient.query({
					...getOwnActivityOptions({
						path: params,
						query: periodQuery(periodFromSearch(search)),
					}),
					retry: false,
				});
				return (
					Object.values(counts).some((count) => count > 0) ||
					(await hasOpenWork(context.queryClient, params.workspaceSlug, context.workspace))
				);
			},
		});
		throw redirect({
			to: "/w/$workspaceSlug/work",
			params,
			search: { ...search, view },
			hash: location.hash,
			replace: true,
		});
	},
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loaderDeps: ({ search }) => ({ view: search.view ?? "yours" }),
	// The page before it stays until the code of the tab is there.
	loader: async ({ deps }) => {
		await loadTab(deps.view);
	},
	head: ({ match }) => ({
		meta: [
			{
				title: pageTitle(
					PAGE_LABELS[match.search.view === "workspace" ? "workspace-activity" : "activity"],
				),
			},
		],
	}),
});

function Work() {
	const { view = "yours" } = Route.useSearch();
	return <TabView key={view} tab={workTabs[view]} />;
}
