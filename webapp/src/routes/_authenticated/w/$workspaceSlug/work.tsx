import { createFileRoute, redirect } from "@tanstack/react-router";
import { lazy, Suspense } from "react";

import {
	PERIOD_SEARCH_KEYS,
	WORK_SEARCH_DEFAULTS,
	type WorkSearch,
	workSearchSchema,
} from "@/areas/work/activity/activity-search";
import type { PageView } from "@/lib/commands/navigation-entry";
import { resolvePageView } from "@/lib/commands/page-view";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageTitle } from "@/lib/page-title";
import { hasScmActivity } from "@/lib/provider/provider-terms";
import { carriedSearchParams } from "@/lib/search-params";

const WorkReviews = lazy(async () => {
	const { WorkReviews: Component } = await import("./-WorkReviews");
	return { default: Component };
});
const WorkTab = lazy(async () => {
	const { WorkTab: Component } = await import("./-work-tabs");
	return { default: Component };
});

/** Behind an import of its own, because what both tabs share would otherwise load with every page. */
async function loadTab(view: PageView) {
	const code = await import("./-work-tabs");
	await code.workTabs[view].preload();
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/work")({
	component: Work,
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	staticData: { loadTab },
	validateSearch: workSearchSchema,
	search: {
		// The team and the repositories are this workspace's; only the period carries over.
		middlewares: carriedSearchParams<WorkSearch>(PERIOD_SEARCH_KEYS, WORK_SEARCH_DEFAULTS),
	},
	beforeLoad: async ({ context, params, search, location }) => {
		if (search.view !== undefined || !hasScmActivity(context.workspace?.providerType)) {
			return;
		}
		const view = await resolvePageView({
			workspaceSlug: params.workspaceSlug,
			entry: "activity",
			detail: search.detail,
			hasOwn: async () => {
				const { hasOwnWork } = await import("./-work-tabs");
				return hasOwnWork(context.queryClient, params.workspaceSlug, context.workspace, search);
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
	loaderDeps: ({ search }) => ({ view: search.view ?? "yours" }),
	// The page before it stays until the code of the tab is there.
	loader: async ({ context, deps }) => {
		if (hasScmActivity(context.workspace?.providerType)) {
			await loadTab(deps.view);
		}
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
	const { workspace } = Route.useRouteContext();
	const { workspaceSlug } = Route.useParams();
	return (
		<Suspense fallback={<p role="status">Loading Work…</p>}>
			{hasScmActivity(workspace?.providerType) ? (
				<WorkTab view={view} />
			) : (
				<WorkReviews workspaceSlug={workspaceSlug} />
			)}
		</Suspense>
	);
}
