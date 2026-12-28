import { noop, useQueries, useQuery } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

import {
	getConnectionSyncStatusOptions,
	getIntegrationCatalogOptions,
	getLlmUsageReportOptions,
	getWorkspaceOverviewOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceBudgetSnapshot } from "@/areas/ai-models/admin/usage/WorkspaceBudgetSnapshot";
import {
	connectionNeedsAttention,
	WorkspaceConnectionSnapshot,
} from "@/areas/connections/admin/integrations/WorkspaceConnectionSnapshot";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	ALL_TIME,
	REVIEW_RANGES,
	reviewRangeStart,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { WorkspaceReviewActivity } from "@/areas/reviews/admin/practice-reviews/WorkspaceReviewActivity";
import {
	usePracticeReviewOverview,
	usePracticeReviewQueue,
	usePracticeReviewTiming,
	usePreviousReviewPeriod,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { workspaceSetupPreferenceKey } from "@/areas/workspaces/admin/overview/overview-setup";
import {
	WorkspaceOverviewPage,
	type WorkspaceOverviewState,
} from "@/areas/workspaces/admin/overview/WorkspaceOverviewPage";
import { workspaceSetupRows } from "@/areas/workspaces/admin/settings/workspace-setup";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { useWorkspaceSetup } from "@/areas/workspaces/hooks/use-workspace-setup";
import { useSectionOpen } from "@/components/patterns/page/section-folds";
import { useNow } from "@/hooks/use-now";
import { supportsPracticeFeedback } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { useAuth } from "@/runtime/auth/AuthContext";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/overview")({
	validateSearch: z.object({ range: z.enum(REVIEW_RANGES).default("30d").catch("30d") }),
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	head: () => ({ meta: [{ title: `${PAGE_LABELS["workspace-overview"]} · Hephaestus` }] }),
	beforeLoad: async ({ context, params }) => {
		if (context.administrationWorkspace !== undefined) {
			return { overviewMember: false };
		}
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({ to: "/w/$workspaceSlug", params, replace: true });
		}
		return { overviewMember: true };
	},
	component: OverviewRoute,
});

function OverviewRoute() {
	const { workspaceSlug } = Route.useParams();
	const { overviewMember } = Route.useRouteContext();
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
	const props = {
		workspaceSlug,
		member: overviewMember,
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
		"workspaceSlug" | "member" | "state" | "onRetry" | "retrying"
	>,
) {
	const { workspaceSlug, onRetry } = props;
	const { range } = Route.useSearch();
	const setSearch = useSearchState();
	const { getUserId } = useAuth();
	const [setupOpen, setSetupOpen] = useSectionOpen(
		workspaceSetupPreferenceKey(getUserId(), workspaceSlug),
	);
	const nowMs = useNow();
	const now = new Date(nowMs);
	const path = { workspaceSlug };
	const from = range === ALL_TIME ? undefined : reviewRangeStart(nowMs, range);
	const scope = from === undefined ? {} : rangeScope(from, nowMs);
	const overview = usePracticeReviewOverview(workspaceSlug, from);
	const previous = usePreviousReviewPeriod(workspaceSlug, from, range);
	const queue = usePracticeReviewQueue(workspaceSlug, overview);
	const timing = usePracticeReviewTiming(workspaceSlug, from, overview);
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const practices = useQuery(listPracticesOptions({ path }));
	const usage = useQuery(
		getLlmUsageReportOptions({ path, query: { month: now.toISOString().slice(0, 7) } }),
	);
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
	const budgetStatus = panelState(usage, (report) => ({ status: "ready" as const, report }));
	const setup = useWorkspaceSetup(workspaceSlug);
	const setupRows = setup.status === "ready" ? workspaceSetupRows(setup.facts) : [];
	const activePractices =
		(practices.isError ? undefined : practices.data)?.filter(({ state }) => state === "ACTIVE") ??
		[];
	const feedbackSupported =
		activePractices.length === 0 ||
		activePractices.some(({ kind }) => supportsPracticeFeedback(kind));
	const syncStates =
		integrationStatus.status === "ready"
			? integrationStatus.connections.flatMap(({ sync }) => sync ?? [])
			: [];
	const checks = [
		["review activity", overview],
		["the previous period", previous],
		["the review queue", queue],
		["review time", timing],
		["AI spending", budgetStatus],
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
			setupHidden={!setupOpen}
			setupFacts={setup.status === "ready" ? setup.facts : undefined}
			feedbackSupported={feedbackSupported}
			setupComplete={setupRows.length > 0 && setupRows.every(({ status }) => status === "done")}
			onHideSetup={() => setSetupOpen(false)}
			onShowSetup={() => setSetupOpen(true)}
			setupDetails={<WorkspaceSetupSummary workspaceSlug={workspaceSlug} state={setup} />}
			integrationStatus={
				<WorkspaceConnectionSnapshot workspaceSlug={workspaceSlug} view={integrationStatus} />
			}
			budgetStatus={
				<WorkspaceBudgetSnapshot workspaceSlug={workspaceSlug} view={budgetStatus} now={now} />
			}
			reviewActivity={
				<WorkspaceReviewActivity
					feedbackSupported={feedbackSupported}
					workspaceSlug={workspaceSlug}
					range={range}
					onRangeChange={(next) => {
						void setSearch((search) => ({ ...search, range: next }), { replace: true });
					}}
					scope={scope}
					overview={overview}
					previous={previous}
					queue={queue}
					timing={timing}
					practices={practices.isError ? undefined : practices.data}
				/>
			}
		/>
	);
}
