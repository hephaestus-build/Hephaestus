import {
	createFileRoute,
	redirect,
	retainSearchParams,
	stripSearchParams,
} from "@tanstack/react-router";

import { practiceProfileOverviewRead } from "@/areas/mentoring/conversations/feedback/practice-profile-overview-cache";
import { TabView } from "@/components/patterns/page/TabView";
import type { PageView } from "@/domain/navigation/navigation-entry";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { resolvePageView } from "@/modules/platform/navigation/shared/page-view";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";

import {
	PRACTICES_SEARCH_DEFAULTS,
	type PracticesSearch,
	practicesSearchSchema,
} from "./-practices-search";
import { practicesTabs } from "./-practices-tabs";
import { overviewRead, tilesRead } from "./-workspace-practices-reads";

/** Behind an import of its own, because what both tabs share would otherwise load with every page. */
async function loadTab(view: PageView) {
	const code = await import("./-practices-tabs");
	await code.practicesTabs[view].preload();
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices")({
	component: Practices,
	staticData: { loadTab },
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	// A workspace switch starts the page afresh, so no step seen in the last workspace reads as done here.
	remountDeps: ({ params }) => params.workspaceSlug,
	validateSearch: practicesSearchSchema,
	search: {
		middlewares: [
			// The shortest address that means the same is the one a reader shares. Outermost, so it
			// also strips the defaults the retain below copies into a link that names no search,
			// such as the sidebar's.
			stripSearchParams<PracticesSearch>(PRACTICES_SEARCH_DEFAULTS),
			retainSearchParams<PracticesSearch>(["dir", "feedback"]),
		],
	},
	beforeLoad: async ({ context, params, search, location }) => {
		// With practice reviews off, the page leads to Work, so there is no tab to choose.
		if (search.view === undefined && context.workspace?.practicesEnabled !== false) {
			const view = await resolvePageView({
				workspaceSlug: params.workspaceSlug,
				entry: "practice-profile",
				detail: search.detail,
				// Not the feedback read: that one records that the reader has seen it.
				hasOwn: async () => {
					const { latestReview, activeReview } = await context.queryClient.query({
						...practiceProfileOverviewRead(params.workspaceSlug),
						retry: false,
					});
					return latestReview !== null || activeReview !== null;
				},
			});
			throw redirect({
				to: "/w/$workspaceSlug/practices",
				params,
				search: { ...search, view },
				hash: location.hash,
				replace: true,
			});
		}
		// The loader reads the validated search from here: parsing the address in the split loader would
		// pull the search schema and the page's copy out of the entry chunk into chunks of their own.
		return {
			tab: search.view ?? "yours",
			workspaceFigures: search.view === "workspace" ? search.window : undefined,
		};
	},
	// No loader deps for the window: its change is a search change on this page, which reads the other
	// window itself and shows the current figures marked stale meanwhile.
	loaderDeps: ({ search }) => ({ view: search.view }),
	loader: async ({ context, params }) => {
		if (context.workspace?.practicesEnabled === true && context.workspaceFigures !== undefined) {
			prefetchPageRead(context.queryClient, overviewRead(params.workspaceSlug));
			prefetchPageRead(
				context.queryClient,
				tilesRead(params.workspaceSlug, context.workspaceFigures),
			);
		}
		// The page before it stays until the code of the tab is there.
		await loadTab(context.tab);
	},
	head: ({ match }) => ({
		meta: [
			{
				title: pageTitle(
					PAGE_LABELS[
						match.search.view === "workspace"
							? "practices-across-the-workspace"
							: "practice-profile"
					],
				),
			},
		],
	}),
});

function Practices() {
	const { view = "yours" } = Route.useSearch();
	return <TabView key={view} tab={practicesTabs[view]} />;
}
