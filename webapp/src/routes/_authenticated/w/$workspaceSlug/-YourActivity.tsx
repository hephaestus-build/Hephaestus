import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";

import {
	getOwnActivityBySourceOptions,
	getSourceActivitySummaryOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ProblemDetail, Workspace } from "@/api/types.gen";
import {
	periodFromSearch,
	periodLabel,
	periodQuery,
	previousPeriodLabel,
} from "@/areas/work/activity/activity-period";
import { workStack } from "@/areas/work/activity/activity-search";
import { sourcesOfTools } from "@/areas/work/activity/activity-source";
import { countedTypes, useYears } from "@/areas/work/hooks/use-overview-counts";
import { NoCodeAccount } from "@/areas/work/NoCodeAccount";
import {
	countsOfSources,
	groupsOfSources,
	overviewFromReads,
} from "@/areas/work/overview/overview-reads";
import { WorkCharts } from "@/areas/work/overview/WorkCharts";
import { narrowsPlace, queryOf } from "@/areas/work/work-pages";
import { PracticeReviewsOffNote } from "@/areas/workspaces/onboarding/PracticeReviewsOffNote";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { buttonVariants } from "@/components/ui/button";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { listLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useArtworks, workType } from "@/integrations/registry";
import { settingsLink } from "@/lib/commands/settings-pages";
import { isAvailableReference } from "@/lib/item-reference";
import { entryLabel, PAGE_LABELS } from "@/lib/navigation-labels";
import { combineReadFailures } from "@/lib/panel-state";
import { capitalise } from "@/lib/text";
import { useWorkspaceTools } from "@/lib/workspace-tools";

import { ToolWork, toolPageOf } from "./-ToolWork";
import { useWorkFrame, type WorkFrameOf } from "./-use-work-frame";
import { WorkLevels } from "./-WorkLevels";
import { WorkTablePart } from "./-WorkTablePart";
import { YourAttention } from "./-YourAttention";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const HEADING_ID = "your-work-heading";

/** What the reader did, and what waits for them. */
export function YourActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const frame = useWorkFrame({ title: PAGE_LABELS.activity, headingId: HEADING_ID });
	const stackControls = useDetailStack();
	const tool = toolPageOf(search.tool);
	return (
		<>
			{tool === undefined ? (
				<OwnWork workspaceSlug={workspaceSlug} frame={frame} />
			) : (
				<ToolWork tool={tool} workspaceSlug={workspaceSlug} search={search} frame={frame} />
			)}
			<WorkLevels
				workspaceSlug={workspaceSlug}
				stack={workStack(search.detail)}
				onClose={stackControls.close}
				removedFocusId={HEADING_ID}
				pageLabel={entryLabel("activity")}
				period={periodFromSearch(search)}
			/>
		</>
	);
}

/** The reader's work in the tools that share one list. */
function OwnWork({ workspaceSlug, frame }: { workspaceSlug: string; frame: WorkFrameOf }) {
	const search = Route.useSearch();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const sources = sourcesOfTools(workspace, search.tool);
	const details = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	const hasAccount = details.data && hasCodeAccount(details.data, sources.code);
	// From the reader's own membership, so this page makes no admin read: one would ask for a passkey.
	const { isAdmin } = useWorkspaceAccess();

	if (hasAccount === false && sources.other.length === 0) {
		const hasCode = workspace?.activitySources.some((site) => isAvailableReference(site)) === true;
		return frame({ list: <NoCodeAccount settingsLink={hasCode ? ACCOUNT_LINK : undefined} /> });
	}
	return frame({
		notice:
			isAdmin && workspace?.practicesEnabled === false ? (
				<PracticeReviewsOffNote
					workspaceName={workspace.displayName}
					settingsLink={<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />}
				/>
			) : undefined,
		insights: (
			<>
				<YourAttention workspaceSlug={workspaceSlug} />
				{/* The charts count all your work, not that of a chosen repository or project. */}
				{!narrowsPlace(queryOf(search)) && (
					<OwnCharts workspaceSlug={workspaceSlug} sources={sources} details={details} />
				)}
			</>
		),
		list: <WorkTablePart workspaceSlug={workspaceSlug} />,
	});
}

const ACCOUNT_LINK = (
	<Link
		{...settingsLink("account", "connected-accounts")}
		className={buttonVariants({ variant: "outline" })}
	>
		Connect an account
	</Link>
);

/** Whether the reader has an account in one of these sources of code. */
function hasCodeAccount(workspace: Workspace, code: readonly string[]) {
	return code.length === 0
		? workspace.hasScmIdentity
		: code.some((source) => workspace.ownActivitySources.includes(source));
}

function OwnCharts({
	workspaceSlug,
	sources,
	details,
}: {
	workspaceSlug: string;
	sources: ReturnType<typeof sourcesOfTools>;
	details: UseQueryResult<Workspace, ProblemDetail>;
}) {
	const charts = useOwnCharts(workspaceSlug, sources, details);
	return (
		<WorkCharts {...charts} listLink={(query) => <WorkLevelLink level={listLevel(query)} />} />
	);
}

/**
 * The reads of the reader's own counts: the period of each tool, for the cards, and the last year
 * of each type of work, for the calendars.
 */
function useOwnCharts(
	workspaceSlug: string,
	sources: ReturnType<typeof sourcesOfTools>,
	details: UseQueryResult<Workspace, ProblemDetail>,
) {
	const search = Route.useSearch();
	const period = periodFromSearch(search);
	const path = { workspaceSlug };
	const readsCode =
		sources.code.length > 0 &&
		details.data !== undefined &&
		hasCodeAccount(details.data, sources.code);
	const code = useQuery({
		...getOwnActivityBySourceOptions({ path, query: periodQuery(period) }),
		enabled: readsCode,
		gcTime: 0,
	});
	const readsOther = sources.other.length > 0;
	const other = useQuery({
		...getSourceActivitySummaryOptions({ path, query: { ...periodQuery(period), own: true } }),
		enabled: readsOther,
		gcTime: 0,
	});
	const { tools } = useWorkspaceTools();
	const years = useYears(workspaceSlug, countedTypes(tools, search.tool), {
		own: true,
		today: new Date(useNow()),
	});
	// Each tool names its own counts, so the charts take the words from the tools.
	const artwork = useArtworks(sources.providers);
	return {
		overview: overviewFromReads({
			period: { label: periodLabel(period), previous: previousPeriodLabel(period) },
			// A read that is off keeps its last answer, so a tool that left the workspace would stay on the page.
			summary: readsOther ? countsOfSources(other.data, sources.other) : undefined,
			activityLabel: (tool, kind) => {
				const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
				return noun === undefined ? undefined : capitalise(noun);
			},
			sources: readsCode
				? groupsOfSources(code.data ?? [], sources.code).flatMap(({ source, current }) =>
						isAvailableReference(source)
							? [{ provider: source.origin.provider, people: current }]
							: [],
					)
				: undefined,
			workType,
			years: years.years,
		}),
		failure: combineReadFailures([
			// Without it the page does not know whether the reader has an account in a tool with code.
			sources.code.length > 0 ? details : undefined,
			readsCode ? code : undefined,
			readsOther ? other : undefined,
			...years.reads,
		]),
	};
}
