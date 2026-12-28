import {
	createFileRoute,
	redirect,
	retainSearchParams,
	stripSearchParams,
} from "@tanstack/react-router";

import { TabView } from "@/components/patterns/page/TabView";
import type { PageView } from "@/lib/commands/navigation-entry";
import { resolvePageView } from "@/lib/commands/page-view";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageTitle } from "@/lib/page-title";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";

import {
	PRACTICES_SEARCH_DEFAULTS,
	type PracticesSearch,
	practicesSearchSchema,
} from "./-practices-search";
import { practicesTabs } from "./-practices-tabs";

/** Behind an import of its own, because what both tabs share would otherwise load with every page. */
async function loadTab(view: PageView) {
	const code = await import("./-practices-tabs");
	await code.practicesTabs[view].preload();
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices")({
	component: Practices,
	staticData: { loadTab, workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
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
		if (context.administrationWorkspace !== undefined && search.view !== "workspace") {
			throw redirect({
				to: "/w/$workspaceSlug/practices",
				params,
				search: { ...search, view: "workspace" },
				replace: true,
			});
		}
		if (search.view === undefined) {
			const view =
				context.workspace?.practicesEnabled === false
					? "workspace"
					: await resolvePageView({
							workspaceSlug: params.workspaceSlug,
							entry: "practice-profile",
							detail: search.detail,
							// Not the feedback read: that one records that the reader has seen it.
							hasOwn: async () => {
								const { getOwnPracticeProfileOverviewOptions } =
									await import("@/api/@tanstack/react-query/getOwnPracticeProfileOverview.gen");
								const { latestReview, activeReview } = await context.queryClient.query({
									...getOwnPracticeProfileOverviewOptions({ path: params }),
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
			workspaceFigures: search.view === "workspace",
			figureWindow: search.window,
		};
	},
	// No loader deps for the window: its change is a search change on this page, which reads the other
	// window itself and shows the current figures marked stale meanwhile.
	loaderDeps: ({ search }) => ({ view: search.view }),
	loader: async ({ context, params }) => {
		if (
			context.workspace?.practicesEnabled === true &&
			context.workspaceFigures &&
			context.administrationWorkspace === undefined
		) {
			const { figuresRead, overviewRead } = await import("./-workspace-practices-reads");
			prefetchPageRead(context.queryClient, overviewRead(params.workspaceSlug));
			prefetchPageRead(
				context.queryClient,
				figuresRead(params.workspaceSlug, context.figureWindow),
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
