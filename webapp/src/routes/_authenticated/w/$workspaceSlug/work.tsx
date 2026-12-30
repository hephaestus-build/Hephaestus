import type { QueryClient } from "@tanstack/react-query";
import { createFileRoute, notFound, redirect } from "@tanstack/react-router";
import type { OpenWork } from "@/api/types.gen";

import {
	getOpenWorkOptions,
	getOwnActivityBySourceOptions,
	getOwnActivityOptions,
	getOwnActivityWorkOptions,
	getSourceActivityOptions,
	getWorkSourcesOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodQuery } from "@/areas/work/activity/activity-period";
import {
	PERIOD_SEARCH_KEYS,
	WORK_SEARCH_DEFAULTS,
	type WorkSearch,
	workSearchSchema,
} from "@/areas/work/activity/activity-search";
import { activityScope, pageActivitySelection } from "@/areas/work/activity/activity-source";
import { TabView } from "@/components/patterns/page/TabView";
import type { PageView } from "@/lib/commands/navigation-entry";
import { resolvePageView } from "@/lib/commands/page-view";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageTitle } from "@/lib/page-title";
import { carriedSearchParams } from "@/lib/search-params";
import { workspaceListGateOptions } from "@/runtime/auth/guard";

import { workTabs } from "./-work-tabs";
import { WorkHead } from "./-WorkHead";
import { WorkItemLinks } from "./-WorkItemLinks";

/** Work that waits for them now counts as their own, also with nothing done in the period. */
async function hasOpenWork(queryClient: QueryClient, workspaceSlug: string, source?: string) {
	const openWork = await queryClient.query({
		...getOpenWorkOptions({
			path: { workspaceSlug },
			...(source === undefined ? {} : { query: { source } }),
		}),
		retry: false,
	});
	return hasItems(openWork);
}
function hasItems(openWork: OpenWork) {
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
		if (
			!workspaceItem ||
			search.source === "" ||
			search.repo?.some((key) => key.startsWith("source:")) === true
		) {
			throw notFound();
		}
		// A member can submit work without connecting an account. Neither list decides item access.
		const scope = activityScope(search);
		const grants = scope.combined
			? await context.queryClient.query({
					...getWorkSourcesOptions({ path: params }),
					retry: false,
				})
			: [];
		const selection = pageActivitySelection(workspaceItem.activitySources, search, [
			...workspaceItem.workSources,
			...grants,
		]);
		// The filter of one tool has no place under all tools, so an address of all tools loses it.
		if (selection.ambiguous && (search.repo?.length ?? 0) > 0) {
			throw redirect({
				to: "/w/$workspaceSlug/work",
				params,
				search: { ...search, repo: undefined },
				hash: location.hash,
				replace: true,
			});
		}
		if (selection.ambiguous || (search.source !== undefined && !selection.selected)) {
			throw notFound();
		}
		// Only a scoped address needs to retain an implicit connection.
		const source = scope.scoped ? selection.sourceKey : search.source;
		if (search.view !== undefined && search.source === source) {
			return { grants };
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
					if (selection.readOther) {
						const page = await context.queryClient.query({
							...getSourceActivityOptions({
								path: params,
								query: {
									...periodQuery(periodFromSearch(search)),
									own: true,
									source: selection.sourceKey,
									size: 1,
								},
							}),
							gcTime: 0,
							retry: false,
						});
						if (page.content.length > 0) {
							return true;
						}
					}
					if (!selection.readCode || !selection.hasOwnCode(workspace)) {
						return false;
					}
					if (selection.all) {
						if (!selection.readOther) {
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
						}
						const groups = await context.queryClient.query({
							...getOwnActivityBySourceOptions({
								path: params,
								query: periodQuery(periodFromSearch(search)),
							}),
							retry: false,
							gcTime: 0,
						});
						return groups.some(({ openWork }) => hasItems(openWork));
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
			search: { ...search, view, source },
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
