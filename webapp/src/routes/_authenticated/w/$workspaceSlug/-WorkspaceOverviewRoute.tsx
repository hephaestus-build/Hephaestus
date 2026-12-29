import { noop, useQueries, useQuery } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";
import { currentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";
import { WorkspaceBudgetLines } from "@/areas/ai-models/admin/usage/WorkspaceBudgetLines";

import {
	getConnectionSyncStatusOptions,
	getIntegrationCatalogOptions,
	getLlmUsageReportOptions,
	getActivePracticeComparisonsOptions,
	getWorkspaceOverviewOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { connectionNeedsAttention } from "@/areas/connections/admin/integrations/WorkspaceConnectionSnapshot";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { WorkspaceActivitySummary } from "@/areas/reviews/admin/overview/WorkspaceActivitySummary";
import { WorkspaceNowLine } from "@/areas/reviews/admin/overview/WorkspaceNowLine";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { useOverviewPeriod } from "@/areas/reviews/hooks/use-overview-period";
import {
	usePracticeReviewQueue,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { workspaceSetupPreferenceKey } from "@/areas/workspaces/admin/overview/workspace-setup-preference";
import {
	WorkspaceOverviewPage,
	type WorkspaceOverviewState,
} from "@/areas/workspaces/admin/overview/WorkspaceOverviewPage";
import { workspaceSetupRows } from "@/areas/workspaces/admin/settings/workspace-setup";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { useWorkspaceSetup } from "@/areas/workspaces/hooks/use-workspace-setup";
import { supportsPracticeFeedback } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { combinePanelStates, panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { reviewRangeStart } from "@/lib/review-range";
import { useSearchState } from "@/lib/search-params";
import { useAuth } from "@/runtime/auth/AuthContext";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { OverviewReviewDrawer } from "./-OverviewReviewDrawer";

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
	const setSearch = useSearchState();
	const { getUserId } = useAuth();

	const path = { workspaceSlug };
	// One day is too short to judge a practice, so the Overview starts at a week.
	const shownRange = range === "today" ? "7d" : range;
	const {
		state: period,
		overview,
		previous,
		usage,
		mentoring,
	} = useOverviewPeriod(workspaceSlug, shownRange);
	const queue = usePracticeReviewQueue(workspaceSlug, overview, true);
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const practices = useQuery(listPracticesOptions({ path }));
	const month = useQuery({
		...getLlmUsageReportOptions({ path, query: { month: currentMonthUtc() } }),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const budget = panelState(month, (report) => ({ status: "ready" as const, report }));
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
	const setup = useWorkspaceSetup(workspaceSlug);
	const setupRows = setup.status === "ready" ? workspaceSetupRows(setup.facts) : [];
	const practiceStatus = panelState(practices, (configured) => ({
		status: "ready" as const,
		active: configured.filter(({ state }) => state === "ACTIVE"),
	}));
	// The practice list gives the order. Without it, the practices with results still show.
	const inUse = (practiceStatus.status === "ready" ? practiceStatus.active : []).map(
		({ slug, currentVersion }) => ({ slug, name: currentVersion.name ?? slug }),
	);
	const feedbackSupported =
		practiceStatus.status === "ready" &&
		(practiceStatus.active.length === 0 ||
			practiceStatus.active.some(({ kind }) => supportsPracticeFeedback(kind)) ||
			(overview.status === "ready" &&
				overview.overview.buckets.some((day) => (day.feedback ?? 0) > 0)));
	const syncStates =
		integrationStatus.status === "ready"
			? integrationStatus.connections.flatMap(({ sync }) => sync ?? [])
			: [];
	const checks = [
		["review activity", overview],
		["the previous period", previous],
		["the review queue", queue],
		["active practices", practiceStatus],
		["AI spending", usage],
		["monthly budget", budget],
		["mentoring", mentoring],
		["Calibration", comparisons],
		["the integration catalog", integrationStatus],
		["connection sync status", combinePanelStates(syncStates)],
		["setup details", setup],
	] as const;
	const unchecked = checks.flatMap(([label, check]) => (check.status === "error" ? [label] : []));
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
					if (setup.status === "ready") {
						setup.onRetry?.();
					}
					for (const [, check] of checks) {
						if (check.status === "error") {
							check.onRetry();
						}
					}
				}}
				additionalUnchecked={unchecked}
				stallShownInQueue={
					queue.status === "ready" && queue.queue.profile?.flow.verdict === "STALLED"
				}
				integrationNeedsAttention={
					integrationStatus.status === "ready" &&
					integrationStatus.connections.some(connectionNeedsAttention)
				}
				checkingDetails={
					checks.some(([, check]) => check.status === "loading") ||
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
					<WorkspaceNowLine
						workspaceSlug={workspaceSlug}
						queue={queue}
						mentoring={mentoring}
						comparisons={comparisons}
					/>
				}
				reviewActivity={
					<WorkspaceActivitySummary
						workspaceSlug={workspaceSlug}
						state={period}
						range={shownRange}
						onRangeChange={(next) => {
							void setSearch((search) => ({ ...search, range: next }), { replace: true });
						}}
						practices={practiceStatus.status === "loading" ? undefined : inUse}
						feedbackSupported={feedbackSupported}
						activityLink={(part, days) => (
							<Link
								to="/w/$workspaceSlug/overview/activity"
								params={path}
								search={{ range: shownRange, ...days }}
								hash={part}
							/>
						)}
						budget={
							<WorkspaceBudgetLines
								workspaceSlug={workspaceSlug}
								range={period.status === "ready" ? period.range : shownRange}
								view={budget}
							/>
						}
					/>
				}
			/>
			<OverviewReviewDrawer
				workspaceSlug={workspaceSlug}
				pageLabel={PAGE_LABELS["workspace-overview"]}
				detail={detail}
			/>
		</>
	);
}
