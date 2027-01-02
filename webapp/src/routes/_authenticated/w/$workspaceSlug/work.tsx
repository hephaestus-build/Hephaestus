import type { QueryClient } from "@tanstack/react-query";
import { createFileRoute, lazyRouteComponent, notFound, redirect } from "@tanstack/react-router";

import type { ListWorkItemsData } from "@/api/types.gen";
import { workspaceListGateOptions } from "@/app/access/workspace-gate";
import { useConversationAnswers } from "@/app/shell/use-conversation-in-navigation";
import type { PageView } from "@/domain/navigation/navigation-entry";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useLazyComponent } from "@/lib/lazy-component";
import { carriedSearchParams } from "@/lib/search-params";
import {
	periodFromSearch,
	periodUtcDays,
} from "@/modules/context/queries/activity/activity-period";
import {
	PERIOD_SEARCH_KEYS,
	WORK_SEARCH_DEFAULTS,
	type WorkSearch,
	workSearchSchema,
} from "@/modules/context/queries/activity/activity-search";
import { workList } from "@/modules/context/queries/work/work-cache";
import { useAskAboutItem } from "@/modules/mentoring/sessions/question-subject";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { resolvePageView } from "@/modules/platform/navigation/shared/page-view";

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
			...workList(workspaceSlug, { ...question, size: 1 }),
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
		<WorkHead>
			<WorkItemLinks>
				<WorkTab key={view} view={view} />
			</WorkItemLinks>
		</WorkHead>
	);
}

const WorkItem = lazyRouteComponent(async () => import("./-WorkItem"), "WorkItem");

/** Mount it with the tab as its `key`, because it keeps the component it starts with. */
function WorkTab({ view }: { view: PageView }) {
	const { workspaceSlug } = Route.useParams();
	const Tab = useLazyComponent(workTabs[view]);
	const canAsk = useConversationAnswers();
	const ask = useAskAboutItem(workspaceSlug);
	return <Tab renderItem={(item) => <WorkItem {...item} />} onAsk={canAsk ? ask : undefined} />;
}
