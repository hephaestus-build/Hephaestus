import type { QueryClient } from "@tanstack/react-query";
import { createFileRoute, notFound, redirect } from "@tanstack/react-router";

import { listWorkItemsOptions } from "@/api/@tanstack/react-query.gen";
import type { ListWorkItemsData } from "@/api/types.gen";
import { periodFromSearch, periodUtcDays } from "@/areas/context/items/activity/activity-period";
import {
	PERIOD_SEARCH_KEYS,
	WORK_SEARCH_DEFAULTS,
	type WorkSearch,
	workSearchSchema,
} from "@/areas/context/items/activity/activity-search";
import { TabView } from "@/components/patterns/page/TabView";
import type { PageView } from "@/domain/navigation/navigation-entry";
import { resolvePageView } from "@/domain/navigation/page-view";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageTitle } from "@/domain/navigation/page-title";
import { carriedSearchParams } from "@/lib/search-params";
import { workspaceListGateOptions } from "@/runtime/auth/guard";

import { workTabs } from "./-work-tabs";
import { WorkHead } from "./-WorkHead";
import { WorkItemLinks } from "./-WorkItemLinks";

/**
 * Whether the reader has work of their own: something they did in the period, or open work of
 * theirs now, which counts also with nothing done in the period.
 */
async function hasOwnWork(queryClient: QueryClient, workspaceSlug: string, search: WorkSearch) {
	const own = { person: ["me"], tool: search.tool };
	const days = periodUtcDays(periodFromSearch(search), new Date());
	const questions: NonNullable<ListWorkItemsData["query"]>[] = [
		{ ...own, ...days, of: "activity" },
		{ ...own, status: ["draft", "changes", "failed", "review", "merge", "open"] },
	];
	for (const question of questions) {
		const page = await queryClient.query({
			...listWorkItemsOptions({ path: { workspaceSlug }, query: { ...question, size: 1 } }),
			gcTime: 0,
			retry: false,
		});
		if (page.content.length > 0) {
			return true;
		}
	}
	return false;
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
		// The filters are this workspace's; only the period carries over.
		middlewares: carriedSearchParams<WorkSearch>(PERIOD_SEARCH_KEYS, WORK_SEARCH_DEFAULTS),
	},
	beforeLoad: async ({ context, params, search, location }) => {
		const listed = await context.queryClient.query(workspaceListGateOptions());
		const workspaceItem = listed.find((item) => item.workspaceSlug === params.workspaceSlug);
		if (!workspaceItem) {
			throw notFound();
		}
		if (search.view !== undefined) {
			return;
		}
		const view = await resolvePageView({
			workspaceSlug: params.workspaceSlug,
			entry: "activity",
			detail: search.detail,
			hasOwn: async () => hasOwnWork(context.queryClient, params.workspaceSlug, search),
		});
		throw redirect({
			to: "/w/$workspaceSlug/work",
			params,
			search: { ...search, view },
			hash: location.hash,
			replace: true,
		});
	},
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
	return (
		<WorkHead view={view}>
			<WorkItemLinks>
				<TabView key={view} tab={workTabs[view]} />
			</WorkItemLinks>
		</WorkHead>
	);
}
