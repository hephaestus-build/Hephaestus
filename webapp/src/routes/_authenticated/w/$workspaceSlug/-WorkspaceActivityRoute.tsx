import { useQuery } from "@tanstack/react-query";
import { getRouteApi, Link, useLocation } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	countReviewFeedbackByLocationOptions,
	getIntegrationCatalogOptions,
	getLlmUsageReportOptions,
	listReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import { currentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";
import { WorkspaceBudgetSnapshot } from "@/areas/ai-models/admin/usage/WorkspaceBudgetSnapshot";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import {
	daysOfSelection,
	hasFewReviews,
	type PeriodState,
	type PeriodView,
	selectedSearch,
	selectionOfDays,
} from "@/areas/reviews/admin/overview/overview-period";
import { WorkspaceActivityPage } from "@/areas/reviews/admin/overview/WorkspaceActivityPage";
import { useOverviewPeriod } from "@/areas/reviews/hooks/use-overview-period";
import {
	usePracticeReviewTiming,
	useSettleWhenReviewsFinish,
} from "@/areas/reviews/hooks/use-practice-review-overview";
import { toUtcDayParam, utcDayWindow } from "@/lib/date-range-search";
import { panelState, queryLoadState } from "@/lib/panel-state";
import { isScmProvider } from "@/lib/provider/provider-terms";
import { useSearchState } from "@/lib/search-params";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

import { OverviewReviewDrawer } from "./-OverviewReviewDrawer";

const route = getRouteApi("/_authenticated/w/$workspaceSlug/overview_/activity");

export function WorkspaceActivityRoute() {
	const { workspaceSlug } = route.useParams();
	const { range, from, to, detail } = route.useSearch();
	const setSearch = useSearchState();
	const path = { workspaceSlug };
	// Today is the last day of the week's axis, so choosing it moves nothing.
	const today = range === "today";
	const {
		state,
		overview,
		from: firstDay,
	} = useOverviewPeriod(workspaceSlug, today ? "7d" : range, "activity");
	useSettleWhenReviewsFinish(workspaceSlug, overview);
	const timing = usePracticeReviewTiming(workspaceSlug, firstDay, overview);
	const view = state.status === "ready" ? state : undefined;
	const shown = view?.period.overview;
	const day = today && shown ? toUtcDayParam(new Date(shown.to.getTime() - 1)) : undefined;
	const selection =
		shown && selectionOfDays(shown, day === undefined ? { from, to } : { from: day });

	const delivered = useLocations(workspaceSlug, view, "DELIVERED", shown?.feedback?.delivered);
	const withheld = useLocations(workspaceSlug, view, "WITHHELD", shown?.feedback?.withheld);
	const work = useQuery({
		...listReviewsOptions({
			path,
			query: {
				...(view && utcDayWindow(selectedSearch(view.period.overview, view.scope, selection))),
				liveOnly: true,
				size: 5,
			},
		}),
		enabled: shown !== undefined && (selection !== undefined || hasFewReviews(shown)),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const month = useQuery({
		...getLlmUsageReportOptions({ path, query: { month: currentMonthUtc() } }),
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const catalog = useQuery(getIntegrationCatalogOptions({ path }));
	const providers = (catalog.isSuccess ? catalog.data : [])
		.filter((entry) => liveConnectionId(entry) !== undefined)
		.map(({ kind }) => kind)
		.filter(isScmProvider);
	useScrollToPart(state);

	return (
		<>
			<WorkspaceActivityPage
				workspaceSlug={workspaceSlug}
				overviewLink={
					<Link
						to="/w/$workspaceSlug/overview"
						params={path}
						search={{ range: today ? "7d" : range }}
					/>
				}
				state={
					view
						? {
								...view,
								details: {
									"review timing": timing,
									"feedback destinations": queryLoadState(delivered),
									"withheld feedback destinations": queryLoadState(withheld),
									"connected services": queryLoadState(catalog),
								},
								period: {
									...view.period,
									timing: timing.status === "ready" && !timing.stale ? timing.timing : undefined,
									delivered: delivered.isSuccess ? delivered.data : undefined,
									withheld: withheld.isSuccess ? withheld.data : undefined,
								},
							}
						: state
				}
				range={range}
				onRangeChange={(next) => {
					void setSearch((search) => ({ ...search, range: next, from: undefined, to: undefined }), {
						replace: true,
					});
				}}
				selection={selection}
				onSelectionChange={(next) => {
					if (shown) {
						void setSearch(
							(search) => ({
								...search,
								range: today ? "7d" : range,
								...daysOfSelection(shown, next),
							}),
							{ replace: true },
						);
					}
				}}
				work={panelState(work, ({ content, totalElements }) => ({
					status: "ready" as const,
					reviews: content,
					total: totalElements,
				}))}
				provider={providers.length === 1 ? providers[0] : undefined}
				budget={
					<WorkspaceBudgetSnapshot
						range={range}
						workspaceSlug={workspaceSlug}
						view={panelState(month, (report) => ({ status: "ready" as const, report }))}
					/>
				}
			/>
			<OverviewReviewDrawer workspaceSlug={workspaceSlug} pageLabel="Activity" detail={detail} />
		</>
	);
}

function useLocations(
	workspaceSlug: string,
	view: PeriodView | undefined,
	state: "DELIVERED" | "WITHHELD",
	count: number | null | undefined,
) {
	return useQuery({
		...countReviewFeedbackByLocationOptions({
			path: { workspaceSlug },
			query: { ...utcDayWindow(view?.scope ?? {}), state: [state] },
		}),
		enabled: (count ?? 0) > 0,
		refetchInterval: BACKGROUND_POLL_MS,
	});
}

/** On a direct visit, the part that the address names appears only after its figures load. */
function useScrollToPart(state: PeriodState) {
	const part = useLocation({ select: ({ hash }) => hash });
	const ready =
		state.status === "ready" &&
		(part === "reviews" ||
			part === "results" ||
			(part === "mentoring" && state.mentoring?.status !== "loading") ||
			(part === "resources" &&
				state.usage?.status !== "loading" &&
				state.mentoring?.status !== "loading"));
	useEffect(() => {
		if (ready) {
			document.getElementById(part)?.scrollIntoView();
		}
	}, [ready, part]);
}
