import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";
import {
	getOwnActivityBySourceOptions,
	getSourceActivitySummaryOptions,
	getWorkspaceOptions,
	resolveReviewContextOptions,
} from "@/api/@tanstack/react-query.gen";
import type { OwnActivitySource } from "@/api/types.gen";
import {
	type ActivityPeriod,
	periodLabel,
	periodQuery,
	periodFromSearch,
	periodSearch,
	previousPeriodName,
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

import { settingsLink } from "@/lib/commands/settings-pages";
import { address } from "@/lib/external-address";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isAvailableReference, type ProviderReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";

import { toast } from "@/lib/toast";

import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { ACTIVITY_CATEGORY_DEFS, activityCategory } from "@/areas/work/activity/activity-kind-defs";

import {
	openCategory,
	SELF_WORK_LEVEL_KINDS,
	workStack,
} from "@/areas/work/activity/activity-search";
import type { activitySelection } from "@/areas/work/activity/activity-source";
import type { GroupState } from "@/areas/work/activity/ActivityGroups";
import type { OpenWorkState } from "@/areas/work/activity/OpenWorkSections";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import {
	useActivityPerson,
	useMemberTimeline,
	useActivityWork,
	useOpenWork,
} from "@/areas/work/hooks/use-activity";
import {
	openWorkIsCut,
	openWorkTableState,
	type OpenWorkReads,
} from "@/areas/work/open-work-table";
import {
	type ActivityAccount,
	ActivityPage,
	type YourWorkView,
} from "@/areas/work/overview/ActivityPage";
import {
	countsOfSources,
	groupsOfSources,
	overviewFromReads,
	type OverviewReads,
} from "@/areas/work/overview/overview-reads";
import { groupLink } from "@/areas/work/work-pages";
import { PracticeReviewsOffNote } from "@/areas/workspaces/onboarding/PracticeReviewsOffNote";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { itemLevel, listLevel, placeLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useArtworks, workType } from "@/integrations/registry";

import { buttonVariants } from "@/components/ui/button";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { problemDetailOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { capitalise, hasText } from "@/lib/text";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const REQUEST_REVIEW_MUTATION_KEY = ["activityRequestReview"];

const NOT_REQUESTABLE = "You cannot request a review of this work.";

/** A row's ask: the provider work and the import that the row identifies. */
interface WorkReviewAsk {
	path: { workspaceSlug: string; id: number };
	reference: ProviderReference;
}

/** Said the way a problem detail says it, so the failure toast reads it like any other. */
function notRequestable(reason?: string): Error {
	const detail = reason ?? NOT_REQUESTABLE;
	return Object.assign(new Error(detail), { detail });
}

const HEADING_ID = "your-work-heading";

/** What the reader did, and what waits for them. */
export function YourActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const detailStack = workStack(search.detail, SELF_WORK_LEVEL_KINDS);
	// The page starts with the charts and the table. An address that names a list shows that list.
	const view = search.list === "people" ? "timeline" : (search.list ?? "overview");
	const { selection, grammar, provider, toolFilter } = useActivityFilters(workspace, search);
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
		own: true as const,
		repo: selection.repo,
		enabled: selection.readCode && account.status === "ready",
	};
	const category = openCategory(detailStack);
	const singleAccount = scope.enabled && !selection.all;
	const openWork = useOpenWork({
		workspaceSlug,
		source: selection.sourceKey,
		enabled: singleAccount,
	});
	const overview = useActivityPerson({ ...scope, enabled: singleAccount });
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
		view,
		account,
		sources: ownSources(groups, singleAccount ? overview : undefined, provider),
	});
	const openReads = openReadsOf(groups, singleAccount ? openWork : undefined);
	const timelineRequest = {
		...scope,
		repo: selection.timelineRepo,
		// Your own copy is headed by what it is; a member's or a team's names whose it is.
		copy: { title: "Activity", people: false },
	} as const;
	const timeline = useMemberTimeline(
		timelineRequest,
		selection.readOther,
		selection.sourceKey,
		view !== "trends" && (account.status === "ready" || account.status === "none"),
	);
	const categoryWorkLog = useActivityWork({
		...scope,
		kinds: category ? ACTIVITY_CATEGORY_DEFS[category].kinds : undefined,
		copy: {
			title: workLogTitle(category ? activityCategory(category, grammar).label : "Activity"),
			people: false,
		},
		enabled: scope.enabled && category !== undefined,
	});

	const mayRequestReview = workspace?.practicesEnabled === true;
	// From the reader's own membership, so this page makes no admin read: one would ask for a passkey.
	const { isAdmin } = useWorkspaceAccess();
	const practiceReviewsOff = isAdmin && workspace?.practicesEnabled === false;
	const queryClient = useQueryClient();
	const reviewRequest = useRequestPracticeReview(workspaceSlug);
	const requestKey = [...REQUEST_REVIEW_MUTATION_KEY, workspaceSlug];
	// The row's work is the provider's; the review is asked for the practice item, which only the
	// work's review context names. One mutation spans both, so the row stays busy until the answer.
	const requestForWork = useMutation({
		mutationKey: requestKey,
		mutationFn: async ({ path, reference }: WorkReviewAsk) => {
			if (!isAvailableReference(reference)) {
				throw notRequestable();
			}
			const url = address(reference.url)?.href;
			const source = reference.origin.sourceKey;
			if (!hasText(url) || !hasText(source)) {
				throw notRequestable();
			}
			const context = await queryClient.query({
				...resolveReviewContextOptions({
					path: { workspaceSlug: path.workspaceSlug },
					query: { url, source },
				}),
				staleTime: 0,
			});
			const resolved = context.item?.reference;
			if (
				!context.requestAllowed ||
				context.item === undefined ||
				!isAvailableReference(resolved) ||
				resolved.origin.sourceKey !== source ||
				resolved.kind !== reference.kind ||
				resolved.id !== reference.id
			) {
				throw notRequestable(context.reasonDescription);
			}
			// The ask reports its own answer and failure; only the lookup's failure is reported below.
			return reviewRequest.askAndSettle(context.item.id);
		},
		onError: (error) =>
			toast.error("We could not request the review", {
				description: problemDetailOf(error, "Try again in a moment."),
			}),
	});
	const requesting = usePendingMutationIds(requestKey, (variables) => pathNumber(variables, "id"));
	// The receipt is the latest row ask's own answer, read off the mutation that spans its lookup and
	// request. The inner ask follows whichever request was sent last, which can be another
	// workspace's that finished its lookup later.
	const answered =
		requestForWork.variables?.path.workspaceSlug === workspaceSlug
			? requestForWork.data
			: undefined;
	const acceptedReviewId = answered?.status === "SUBMITTED" ? answered.reviewId : undefined;

	const reviewRequestedNotice =
		mayRequestReview && acceptedReviewId !== undefined ? (
			<ReviewRequestedNotice
				review={<ReviewLink workspaceSlug={workspaceSlug} reviewId={acceptedReviewId} />}
			/>
		) : undefined;

	return (
		<ActivityProvider value={provider}>
			<ActivityPage
				view={view}
				headingId={HEADING_ID}
				charts={charts.overview}
				chartsError={charts.failure}
				table={openReads && openWorkTableState(openReads)}
				tableCut={openReads?.status === "ready" && openWorkIsCut(openReads.openWork)}
				groupings={[
					{
						key: "type",
						label: "Type",
						link: <Link {...groupLink(workspaceSlug, search, "type")} />,
					},
				]}
				rowItemLink={(id) => <WorkLevelLink level={itemLevel(id)} />}
				listLink={(query) => <WorkLevelLink level={listLevel(query)} />}
				placeLink={(key) => <WorkLevelLink level={placeLevel(key)} />}
				itemLink={(id, at) => <WorkLevelLink level={itemLevel(id)} levelSearch={{ at }} />}
				onViewChange={(list) => {
					void setSearch((previous) => ({ ...previous, list }), { state: true, replace: true });
				}}
				toolFilter={toolFilter}
				groups={groups}
				summary={
					selection.readOther && view === "trends"
						? panelState(charts.summary, (summary) => ({ status: "ready" as const, summary }))
						: undefined
				}
				itemsOnly={selection.readOther && (!selection.readCode || account.status === "none")}
				reviewNow={
					mayRequestReview
						? {
								onReviewNow: (work) =>
									requestForWork.mutate({
										path: { workspaceSlug, id: work.id },
										reference: work.reference,
									}),
								requesting,
							}
						: undefined
				}
				notice={
					practiceReviewsOff ? (
						<PracticeReviewsOffNote
							workspaceName={workspace.displayName}
							settingsLink={
								<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />
							}
						/>
					) : (
						reviewRequestedNotice
					)
				}
				account={account}
				period={period}
				onPeriodChange={(next) => {
					void setSearch((previous) => ({ ...previous, ...periodSearch(next) }), {
						state: true,
						replace: true,
					});
				}}
				openWork={openWork}
				overview={overview}
				timeline={timeline}
			/>
			<WorkLevels
				workspaceSlug={workspaceSlug}
				kinds={SELF_WORK_LEVEL_KINDS}
				stack={scope.enabled || selection.readOther ? detailStack : []}
				onClose={stackControls.close}
				pageLabel={entryLabel("activity")}
				period={period}
				owner={{ overview, workLog: timeline, categoryWorkLog }}
			/>
		</ActivityProvider>
	);
}

interface OwnChartsRequest {
	workspaceSlug: string;
	period: ActivityPeriod;
	selection: Pick<
		ReturnType<typeof activitySelection>,
		"readOther" | "sourceKey" | "choices" | "otherSources"
	>;
	view: YourWorkView;
	account: ActivityAccount;
	/** The reader's own days of each code tool, for the card of the tool. */
	sources: OverviewReads["sources"];
}

/**
 * The reads of the reader's own counts outside code: the period, for the charts and the trends,
 * and the last year, for the calendars of the charts.
 */
function useOwnCharts({
	workspaceSlug,
	period,
	selection,
	view,
	account,
	sources,
}: OwnChartsRequest) {
	const wanted = selection.readOther && account.status !== "loading" && account.status !== "error";
	const summary = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { ...periodQuery(period), own: true, source: selection.sourceKey },
		}),
		enabled: wanted && (view === "trends" || view === "overview"),
		gcTime: 0,
	});
	const onCharts = wanted && view === "overview";
	// The calendar of each tool counts the last year, whatever period the page counts.
	const year = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { range: "1y", own: true, source: selection.sourceKey },
		}),
		enabled: onCharts,
		gcTime: 0,
	});
	// Each tool names its own counts, so the charts take the words from the tools.
	const artwork = useArtworks(selection.choices.map((choice) => choice.provider));
	return {
		summary,
		overview: overviewFromReads({
			period: {
				label: periodLabel(period),
				previous: capitalise(previousPeriodName(period) ?? ""),
			},
			// A read that is off keeps its last answer, so a tool that left the workspace would stay on the page.
			summary: onCharts ? countsOfSources(summary.data, selection.otherSources) : undefined,
			year: onCharts ? countsOfSources(year.data, selection.otherSources) : undefined,
			activityLabel: (tool, kind) => {
				const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
				return noun === undefined ? undefined : capitalise(noun);
			},
			sources: view === "overview" ? sources : undefined,
			requestLabel: (tool) => workType(tool, ITEM_KIND.pullRequest)?.label,
		}),
		failure: onCharts ? combineReadFailures([summary, year]) : undefined,
	};
}

/**
 * The reader's own requests by day, per code tool: one read per connection, or the one read of a
 * single account under the tool that it belongs to.
 */
function ownSources(
	grouped: GroupState<OwnActivitySource> | undefined,
	single: ReturnType<typeof useActivityPerson> | undefined,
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

/** The open work that the page read: one read per connection, or the one read of a single account. */
function openReadsOf(
	grouped: GroupState<OwnActivitySource> | undefined,
	single: OpenWorkState | undefined,
): OpenWorkReads | undefined {
	if (grouped?.status === "ready") {
		return {
			status: "ready",
			openWork: grouped.groups.flatMap(({ source, openWork }) =>
				isAvailableReference(source) ? [openWork] : [],
			),
		};
	}
	if (single?.status === "ready") {
		return { status: "ready", openWork: [single.openWork] };
	}
	return grouped ?? single;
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
