import { useQuery } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";
import {
	getOwnActivityBySourceOptions,
	getSourceActivitySummaryOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import type { OwnActivitySource } from "@/api/types.gen";
import {
	type ActivityPeriod,
	periodLabel,
	periodQuery,
	periodFromSearch,
	periodSearch,
	previousPeriodLabel,
} from "@/areas/work/activity/activity-period";
import {
	combineReadFailures,
	panelState,
	combinePanelStates,
	queryLoadState,
	type LoadState,
} from "@/lib/panel-state";

import { ActivityProvider } from "@/areas/work/activity/activity-grammar";

import { useActivityFilters } from "./-use-activity-filters";
import { WorkLevels } from "./-WorkLevels";
import { WorkTablePart } from "./-WorkTablePart";
import { YourAttention } from "./-YourAttention";

import { settingsLink } from "@/lib/commands/settings-pages";
import { isAvailableReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";

import { workStack } from "@/areas/work/activity/activity-search";
import type { activitySelection } from "@/areas/work/activity/activity-source";
import type { GroupState } from "@/areas/work/activity/ActivityGroups";
import { useOwnActivity } from "@/areas/work/hooks/use-activity";
import { countedTypes, useYears } from "@/areas/work/hooks/use-overview-counts";
import { type ActivityAccount, ActivityPage } from "@/areas/work/overview/ActivityPage";
import {
	countsOfSources,
	groupsOfSources,
	overviewFromReads,
	type OverviewReads,
} from "@/areas/work/overview/overview-reads";
import { PracticeReviewsOffNote } from "@/areas/workspaces/onboarding/PracticeReviewsOffNote";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { itemLevel, listLevel, placeLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useArtworks, workType } from "@/integrations/registry";

import { buttonVariants } from "@/components/ui/button";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useSearchState } from "@/lib/search-params";
import { capitalise } from "@/lib/text";
import { useWorkspaceTools } from "@/lib/workspace-tools";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const HEADING_ID = "your-work-heading";

/** What the reader did, and what waits for them. */
export function YourActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const { selection, provider, toolFilter } = useActivityFilters(workspace, search);
	const membership = useQuery(workspaceMembershipQueryOptions(workspaceSlug));
	const details = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	const account = accountOf(
		combinePanelStates([queryLoadState(membership), queryLoadState(details)]),
		details.data !== undefined && selection.hasOwnCode(details.data),
		workspace?.activitySources.some((site) => site.availability === "AVAILABLE") === true,
	);

	const stackControls = useDetailStack();

	const period = periodFromSearch(search);
	const scope = {
		workspaceSlug,
		period,
		repo: selection.repo,
		enabled: selection.readCode && account.status === "ready",
	};
	const singleAccount = scope.enabled && !selection.all;
	const overview = useOwnActivity({ ...scope, enabled: singleAccount });
	const grouped = selection.all && scope.enabled;
	const groupedRead = useQuery({
		...getOwnActivityBySourceOptions({ path: { workspaceSlug }, query: periodQuery(period) }),
		enabled: grouped,
		gcTime: 0,
	});
	const groups = grouped
		? panelState(groupedRead, (sources) => ({
				status: "ready" as const,
				groups: groupsOfSources(sources, selection.codeSources),
			}))
		: undefined;
	const charts = useOwnCharts({
		workspaceSlug,
		period,
		selection,
		repo: search.repo,
		account,
		sources: ownSources(groups, singleAccount ? overview : undefined, provider),
	});
	// From the reader's own membership, so this page makes no admin read: one would ask for a passkey.
	const { isAdmin } = useWorkspaceAccess();
	const practiceReviewsOff = isAdmin && workspace?.practicesEnabled === false;
	return (
		<ActivityProvider value={provider}>
			<ActivityPage
				headingId={HEADING_ID}
				charts={charts.overview}
				chartsError={charts.failure}
				attention={<YourAttention workspaceSlug={workspaceSlug} />}
				table={<WorkTablePart workspaceSlug={workspaceSlug} />}
				listLink={(query) => <WorkLevelLink level={listLevel(query)} />}
				placeLink={(key) => <WorkLevelLink level={placeLevel(key)} />}
				itemLink={(id, at, type) => (
					<WorkLevelLink level={itemLevel(id, type)} levelSearch={{ at }} />
				)}
				toolFilter={toolFilter}
				groups={groups}
				itemsOnly={selection.readOther && (!selection.readCode || account.status === "none")}
				notice={
					practiceReviewsOff ? (
						<PracticeReviewsOffNote
							workspaceName={workspace.displayName}
							settingsLink={
								<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />
							}
						/>
					) : undefined
				}
				account={account}
				period={period}
				onPeriodChange={(next) => {
					void setSearch((previous) => ({ ...previous, ...periodSearch(next) }), {
						state: true,
						replace: true,
					});
				}}
				overview={overview}
			/>
			<WorkLevels
				workspaceSlug={workspaceSlug}
				stack={scope.enabled || selection.readOther ? workStack(search.detail) : []}
				onClose={stackControls.close}
				pageLabel={entryLabel("activity")}
				period={period}
			/>
		</ActivityProvider>
	);
}

interface OwnChartsRequest {
	workspaceSlug: string;
	period: ActivityPeriod;
	selection: Pick<
		ReturnType<typeof activitySelection>,
		"readOther" | "sourceKey" | "choices" | "codeSources" | "otherSources"
	>;
	/** The repositories of the address. The calendars have no such filter. */
	repo: readonly string[] | undefined;
	account: ActivityAccount;
	/** The reader's own days of each code tool, for the card of the tool. */
	sources: OverviewReads["sources"];
}

/**
 * The reads of the reader's own counts: the period outside code, for the charts, and the last
 * year of each type of work, for the calendars of the charts.
 */
function useOwnCharts({
	workspaceSlug,
	period,
	selection,
	repo,
	account,
	sources,
}: OwnChartsRequest) {
	const known = account.status !== "loading" && account.status !== "error";
	const wanted = selection.readOther && known;
	const summary = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { ...periodQuery(period), own: true, source: selection.sourceKey },
		}),
		enabled: wanted,
		gcTime: 0,
	});
	const { tools } = useWorkspaceTools();
	const years = useYears(
		workspaceSlug,
		known ? countedTypes({ tools, selection, search: { repo } }) : [],
		{ own: true, today: new Date(useNow()) },
	);
	// Each tool names its own counts, so the charts take the words from the tools.
	const artwork = useArtworks(selection.choices.map((choice) => choice.provider));
	return {
		overview: overviewFromReads({
			period: {
				label: periodLabel(period),
				previous: previousPeriodLabel(period),
			},
			// A read that is off keeps its last answer, so a tool that left the workspace would stay on the page.
			summary: wanted ? countsOfSources(summary.data, selection.otherSources) : undefined,
			activityLabel: (tool, kind) => {
				const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
				return noun === undefined ? undefined : capitalise(noun);
			},
			sources,
			workType,
			years: years.years,
		}),
		failure: combineReadFailures([wanted ? summary : undefined, ...years.reads]),
	};
}

/**
 * The reader's own requests by day, per code tool: one read per connection, or the one read of a
 * single account under the tool that it belongs to.
 */
function ownSources(
	grouped: GroupState<OwnActivitySource> | undefined,
	single: ReturnType<typeof useOwnActivity> | undefined,
	provider: string | undefined,
): OverviewReads["sources"] {
	if (grouped?.status === "ready") {
		return grouped.groups.flatMap(({ source, current }) =>
			isAvailableReference(source) ? [{ provider: source.origin.provider, people: current }] : [],
		);
	}
	if (single?.status !== "ready" || single.stale || provider === undefined) {
		return undefined;
	}
	const { actionSeries } = single.overview;
	return actionSeries === undefined
		? undefined
		: [{ provider, people: { ...single.span, actionSeries } }];
}

function accountOf(state: LoadState, hasScmIdentity: boolean, hasCode: boolean): ActivityAccount {
	if (state.status !== "ready" || hasScmIdentity) {
		return state;
	}
	if (!hasCode) {
		return { status: "none" };
	}
	return {
		status: "none",
		settingsLink: (
			<Link
				{...settingsLink("account", "connected-accounts")}
				className={buttonVariants({ variant: "outline" })}
			>
				Connect an account
			</Link>
		),
	};
}
