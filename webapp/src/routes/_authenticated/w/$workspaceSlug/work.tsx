import type { QueryClient } from "@tanstack/react-query";
import { createFileRoute, notFound, redirect } from "@tanstack/react-router";

import {
	getOpenWorkOptions,
	getOwnActivityOptions,
	getOwnActivityWorkOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodQuery } from "@/areas/work/activity/activity-period";
import {
	PERIOD_SEARCH_KEYS,
	WORK_SEARCH_DEFAULTS,
	type WorkSearch,
	workSearchSchema,
} from "@/areas/work/activity/activity-search";
import { activitySources, pageActivitySelection } from "@/areas/work/activity/activity-source";
import { TabView } from "@/components/patterns/page/TabView";
import type { PageView } from "@/lib/commands/navigation-entry";
import { resolvePageView } from "@/lib/commands/page-view";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageTitle } from "@/lib/page-title";
import { carriedSearchParams } from "@/lib/search-params";
import { workspaceListGateOptions } from "@/runtime/auth/guard";

import { workTabs } from "./-work-tabs";

/** Work that waits for them now counts as their own, also with nothing done in the period. */
async function hasOpenWork(queryClient: QueryClient, workspaceSlug: string, source?: string) {
	const openWork = await queryClient.query({
		...getOpenWorkOptions({
			path: { workspaceSlug },
			...(source === undefined ? {} : { query: { source } }),
		}),
		retry: false,
	});
	return [
		openWork.issues,
		openWork.pullRequests,
		openWork.reviewRequests,
		openWork.teamReviewRequests,
	].some(({ content }) => content.length > 0);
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
		const listed = await context.queryClient.query(workspaceListGateOptions());
		const workspaceItem = listed.find((item) => item.workspaceSlug === params.workspaceSlug);
		const selection = pageActivitySelection(workspaceItem?.activitySources ?? [], search);
		if (
			selection.ambiguous ||
			(search.source !== undefined && !selection.selected) ||
			search.repo?.some((key) => key.startsWith("source:")) === true
		) {
			throw notFound();
		}
		// Pin the default on shared links before a new connection can change which source comes first.
		if (search.view !== undefined && search.source === selection.sourceKey) {
			return;
		}
		const view =
			search.view ??
			(await resolvePageView({
				workspaceSlug: params.workspaceSlug,
				entry: "activity",
				detail: search.detail,
				hasOwn: async () => {
					const workspace = await context.queryClient.query({
						...getWorkspaceOptions({ path: params }),
						retry: false,
					});
					if (!workspace.hasScmIdentity) {
						return false;
					}
					if (selection.all) {
						const page = await context.queryClient.query({
							...getOwnActivityWorkOptions({
								path: params,
								query: {
									...periodQuery(periodFromSearch(search)),
									repo: selection.timelineRepo,
									size: 1,
								},
							}),
							retry: false,
						});
						if (page.content.length > 0) {
							return true;
						}
						// Open work has no combined read. Only an empty history needs this check.
						for (const site of activitySources(workspaceItem?.activitySources ?? [])) {
							if (await hasOpenWork(context.queryClient, params.workspaceSlug, site.sourceKey)) {
								return true;
							}
						}
						return false;
					}
					const { counts } = await context.queryClient.query({
						...getOwnActivityOptions({
							path: params,
							query: { ...periodQuery(periodFromSearch(search)), repo: selection.repo },
						}),
						retry: false,
					});
					return (
						Object.values(counts).some((count) => count > 0) ||
						(await hasOpenWork(context.queryClient, params.workspaceSlug, selection.sourceKey))
					);
				},
			}));
		throw redirect({
			to: "/w/$workspaceSlug/work",
			params,
			search: { ...search, view, source: selection.sourceKey },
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
	return <TabView key={view} tab={workTabs[view]} />;
}
