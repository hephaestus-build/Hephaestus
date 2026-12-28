import { noop, useQueries, useQuery } from "@tanstack/react-query";
import { getRouteApi } from "@tanstack/react-router";
import { lazy, Suspense } from "react";
import { currentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";

import {
	countReviewFeedbackByLocationOptions,
	getConnectionSyncStatusOptions,
	getIntegrationCatalogOptions,
	getPeriodUsageOptions,
	getLlmUsageReportOptions,
	getActivePracticeComparisonsOptions,
	getMentoringActivityOptions,
	getWorkspaceOverviewOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { connectionNeedsAttention } from "@/areas/connections/admin/integrations/WorkspaceConnectionSnapshot";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { recordLevel } from "@/areas/reviews/admin/practice-reviews/review-layers";
import { parsePracticeReviewLevels } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	ALL_TIME,
	REVIEW_RANGE_DEFS,
	reviewRangeStart,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import {
	usePracticeReviewOverview,
	usePracticeReviewQueue,
	usePracticeReviewTiming,
	usePreviousReviewPeriod,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { workspaceSetupPreferenceKey } from "@/areas/workspaces/admin/overview/workspace-setup-preference";
import { WorkspaceNow } from "@/areas/workspaces/admin/overview/WorkspaceNow";
import {
	WorkspaceOverviewPage,
	type WorkspaceOverviewState,
} from "@/areas/workspaces/admin/overview/WorkspaceOverviewPage";
import { WorkspaceReviewActivity } from "@/areas/workspaces/admin/overview/WorkspaceReviewActivity";
import { workspaceSetupRows } from "@/areas/workspaces/admin/settings/workspace-setup";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { useWorkspaceSetup } from "@/areas/workspaces/hooks/use-workspace-setup";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { useDrawerOpener } from "@/components/patterns/details/drawer/use-drawer-opener";
import { useNow } from "@/hooks/use-now";
import { utcDayWindow } from "@/lib/date-range-search";
import { supportsPracticeFeedback } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { isScmProvider } from "@/lib/provider/provider-terms";
import { useSearchState } from "@/lib/search-params";
import { useAuth } from "@/runtime/auth/AuthContext";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const OverviewReviewDrawer = lazy(async () =>
	import("./admin/practices/reviews/-PracticeReviewDrawer").then(({ PracticeReviewDrawer }) => ({
		default: PracticeReviewDrawer,
	})),
);

const route = getRouteApi("/_authenticated/w/$workspaceSlug/overview");

export function WorkspaceOverviewRoute() {
	const { workspaceSlug } = route.useParams();

	const path = { workspaceSlug };
	const options = getWorkspaceOverviewOptions({ path });
	const query = useQuery({ ...options, refetchInterval: BACKGROUND_POLL_MS });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);

	let state: WorkspaceOverviewState = { status: "loading" };
	if (query.data !== undefined && (!query.isError || problemIsRetryable(query.error))) {
		state = { status: "ready", overview: query.data, refreshFailed: query.isError };
	} else if (query.isError) {
		state = { status: "error", error: query.error };
	}

	const retry = () => {
		query.refetch().catch(noop);
	};
	const checkedAt = state.status === "ready" ? state.overview.checkedAt.getTime() : undefined;
	const props = {
		workspaceSlug,
		deliveryWindow:
			checkedAt === undefined
				? undefined
				: rangeScope(reviewRangeStart(checkedAt, "30d"), checkedAt),

		state,
		onRetry: retry,
		retrying: query.isRefetching,
	};
	return state.status === "ready" ? (
		<OverviewDetails {...props} />
	) : (
		<WorkspaceOverviewPage {...props} />
	);
}

function OverviewDetails(
	props: Pick<
		React.ComponentProps<typeof WorkspaceOverviewPage>,
		"workspaceSlug" | "state" | "onRetry" | "retrying" | "deliveryWindow"
	>,
) {
	const { workspaceSlug, onRetry } = props;
	const { range, detail } = route.useSearch();
	const stack = parsePracticeReviewLevels(detail);
	const controls = useDetailStack();
	const opener = useDrawerOpener(stack.length > 0);
	const setSearch = useSearchState();
	const { getUserId } = useAuth();
	const nowMs = useNow();

	const path = { workspaceSlug };
	const from = range === ALL_TIME ? undefined : reviewRangeStart(nowMs, range);
	const scope = { ...(from === undefined ? {} : rangeScope(from, nowMs)), liveOnly: true as const };
	const overview = usePracticeReviewOverview(workspaceSlug, from, true);
	const previous = usePreviousReviewPeriod(workspaceSlug, from, range, true);
	const queue = usePracticeReviewQueue(workspaceSlug, overview, true);
	const timing = usePracticeReviewTiming(workspaceSlug, from, overview);
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const practices = useQuery(listPracticesOptions({ path }));
	const period = from === undefined ? { allTime: true } : { from };
	const month = useQuery({
		...getLlmUsageReportOptions({ path, query: { month: currentMonthUtc() } }),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const budget = panelState(month, (report) => ({ status: "ready" as const, report }));
	const usage = useQuery({
		...getPeriodUsageOptions({ path, query: period }),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const before = from
		? { from: new Date(from.getTime() - REVIEW_RANGE_DEFS[range].days * 86_400_000), to: from }
		: undefined;
	const previousUsage = useQuery({
		...getPeriodUsageOptions({ path, query: before }),
		enabled: before !== undefined,
	});
	const previousActivity = useQuery({
		...getMentoringActivityOptions({ path, query: before }),
		enabled: before !== undefined,
	});
	const mentorRead = useQuery({
		...getMentoringActivityOptions({ path, query: period }),
		refetchInterval: ({ state }) =>
			(state.data?.active.length ?? 0) > 0 ? 10_000 : BACKGROUND_POLL_MS,
	});
	// Keep the comparison in Now stable when the admin changes the Activity range.
	const baseline = useQuery({
		...getMentoringActivityOptions({ path, query: { from: reviewRangeStart(nowMs, "30d") } }),
		enabled: () =>
			range !== "30d" &&
			((queue.status === "ready" && queue.queue.running > 0) ||
				(mentorRead.data?.active.length ?? 0) > 0),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const mentoring = panelState(mentorRead, (activity) => ({ status: "ready" as const, activity }));
	const activeRead = useQuery({
		...getActivePracticeComparisonsOptions({ path }),
		refetchInterval: ({ state }) => ((state.data?.length ?? 0) > 0 ? 10_000 : BACKGROUND_POLL_MS),
	});
	const comparisons = panelState(activeRead, (data) => ({
		status: "ready" as const,
		comparisons: data,
	}));
	const catalog = useQuery(getIntegrationCatalogOptions({ path }));
	const entries = catalog.isError ? [] : (catalog.data ?? []);
	const providers = entries
		.filter((entry) => liveConnectionId(entry) !== undefined)
		.map(({ kind }) => kind)
		.filter(isScmProvider);
	const syncs = useQueries({
		queries: entries.map((entry) => {
			const connectionId = liveConnectionId(entry);
			return {
				...getConnectionSyncStatusOptions({ path: { ...path, connectionId: connectionId ?? -1 } }),
				enabled: connectionId !== undefined,
			};
		}),
	});
	const integrationStatus = panelState(catalog, (integrationEntries) => ({
		status: "ready" as const,
		connections: integrationEntries.map((entry, index) => {
			const query = syncs[index];
			return {
				entry,
				sync:
					query !== undefined && liveConnectionId(entry) !== undefined
						? panelState(query, (statusRead) => ({ status: "ready" as const, statusRead }))
						: undefined,
			};
		}),
	}));
	const periodUsage = panelState(usage, (data) => ({ status: "ready" as const, usage: data }));
	const setup = useWorkspaceSetup(workspaceSlug);
	const setupRows = setup.status === "ready" ? workspaceSetupRows(setup.facts) : [];
	const practiceStatus = panelState(practices, (configured) => ({
		status: "ready" as const,
		active: configured.filter(({ state }) => state === "ACTIVE"),
	}));
	const feedbackSupported =
		practiceStatus.status === "ready" &&
		(practiceStatus.active.length === 0 ||
			practiceStatus.active.some(({ kind }) => supportsPracticeFeedback(kind)));
	const deliveredQuery = { ...utcDayWindow(scope), state: ["DELIVERED"] };
	const hasDeliveries =
		feedbackSupported &&
		overview.status === "ready" &&
		!overview.stale &&
		(overview.overview.feedback?.delivered ?? 0) > 0;
	const locations = useQuery({
		...countReviewFeedbackByLocationOptions({ path, query: deliveredQuery }),
		enabled: hasDeliveries,
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const hasWithheld =
		feedbackSupported &&
		overview.status === "ready" &&
		!overview.stale &&
		(overview.overview.feedback?.withheld ?? 0) + (overview.overview.feedback?.rejected ?? 0) > 0;
	const withheldLocations = useQuery({
		...countReviewFeedbackByLocationOptions({
			path,
			query: { ...utcDayWindow(scope), state: ["WITHHELD", "REJECTED"] },
		}),
		enabled: hasWithheld,
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const syncStates =
		integrationStatus.status === "ready"
			? integrationStatus.connections.flatMap(({ sync }) => sync ?? [])
			: [];
	const checks = [
		["review activity", overview],
		["the previous period", previous],
		["the review queue", queue],
		["review time", timing],
		["active practices", practiceStatus],
		["AI spending", periodUsage],
		["monthly budget", budget],
		["mentoring", mentoring],
		["Calibration", comparisons],
		["the integration catalog", integrationStatus],
		["connection sync status", syncStates.find(({ status }) => status === "error")],
		["setup details", setup],
	] as const;
	const unchecked = checks.flatMap(([label, check]) => (check?.status === "error" ? [label] : []));
	if (
		integrationStatus.status === "ready" &&
		integrationStatus.connections.some(
			({ entry, sync }) => entry.connectionState === "ACTIVE" && sync === undefined,
		)
	) {
		unchecked.push("connection sync status");
	}
	if (setup.status === "ready" && setupRows.some(({ status }) => status === "unknown")) {
		unchecked.push("setup details");
	}
	return (
		<>
			<WorkspaceOverviewPage
				{...props}
				onRetry={() => {
					onRetry();
					for (const [, check] of checks) {
						if (check?.status === "error") {
							check.onRetry();
						}
					}
				}}
				additionalUnchecked={unchecked}
				integrationNeedsAttention={
					integrationStatus.status === "ready" &&
					integrationStatus.connections.some(connectionNeedsAttention)
				}
				checkingDetails={
					checks.some(([, check]) => check?.status === "loading") ||
					syncStates.some(({ status }) => status === "loading")
				}
				feedbackSupported={feedbackSupported}
				setupComplete={setupRows.length > 0 && setupRows.every(({ status }) => status === "done")}
				setupDetails={
					<WorkspaceSetupSummary
						workspaceSlug={workspaceSlug}
						state={setup}
						preferenceKey={workspaceSetupPreferenceKey(getUserId(), workspaceSlug)}
						overview
					/>
				}
				now={
					<WorkspaceNow
						baseline={baseline.data?.days}
						workspaceSlug={workspaceSlug}
						queue={queue}
						mentoring={mentoring}
						comparisons={comparisons}
					/>
				}
				reviewActivity={
					<WorkspaceReviewActivity
						locations={
							hasDeliveries
								? panelState(locations, (counts) => ({ status: "ready" as const, counts }))
								: undefined
						}
						withheldLocations={
							hasWithheld
								? panelState(withheldLocations, (counts) => ({ status: "ready" as const, counts }))
								: undefined
						}
						provider={providers.length === 1 ? providers[0] : undefined}
						feedbackSupported={feedbackSupported}
						workspaceSlug={workspaceSlug}
						range={range}
						onRangeChange={(next) => {
							void setSearch((search) => ({ ...search, range: next }), {
								replace: true,
							});
						}}
						scope={scope}
						overview={overview}
						previous={previous}
						usage={periodUsage}
						budget={budget}
						previousActivity={before ? previousActivity.data : undefined}
						previousUsage={before ? previousUsage.data : undefined}
						mentoring={mentoring}
						timing={timing}
					/>
				}
			/>
			{stack.length > 0 && (
				<Suspense fallback={null}>
					<OverviewReviewDrawer
						workspaceSlug={workspaceSlug}
						pageLabel={PAGE_LABELS["workspace-overview"]}
						stack={stack}
						opener={opener}
						onClose={controls.close}
						onOpenOverTrace={(record) => {
							const [trace, over] = stack;
							if (trace?.kind !== "trace") {
								return;
							}
							const level = recordLevel(record);
							if (over === undefined) {
								void controls.push([level]);
							} else {
								void setSearch(
									(search) => ({
										...search,
										detail: [detailStackKey(trace), detailStackKey(level)],
									}),
									{ state: true, replace: true },
								);
							}
						}}
					/>
				</Suspense>
			)}
		</>
	);
}
