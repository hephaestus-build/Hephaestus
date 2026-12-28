import { useQuery } from "@tanstack/react-query";
import { Link, useLocation } from "@tanstack/react-router";
import { z } from "zod";
import { listAdminPracticePagesOptions } from "@/api/@tanstack/react-query.gen";
import { CalibrationChecks } from "@/areas/practices/admin/practices/CalibrationChecks";
import { PracticeCountsTable } from "@/areas/reviews/admin/practice-reviews/PracticeCountsTable";
import { rangeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	REVIEW_RANGES,
	REVIEW_RANGE_OPTIONS,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";

import { usePracticeActivity } from "./-workspace-practices-reads";

export const practiceAnalysisSearch = z.object({
	range: z.enum(REVIEW_RANGES).catch("30d").default("30d"),
	practiceId: z
		.string()
		.regex(/^[1-9][0-9]{0,18}$/u)
		.optional()
		.catch(undefined),
});
export function PracticeAnalysis({
	workspaceSlug,
	search,
	page,
}: {
	workspaceSlug: string;
	search: z.infer<typeof practiceAnalysisSearch>;
	page: "results" | "calibration";
}) {
	const setSearch = useSearchState();
	const href = useLocation({ select: (location) => location.href });
	const { range } = search;
	const calibration = page === "calibration";
	const practices = useQuery(listAdminPracticePagesOptions({ path: { workspaceSlug } }));
	const { current, activity } = usePracticeActivity(workspaceSlug, range, true, calibration);
	const load = combinePanelStates([
		queryLoadState(practices),
		queryLoadState(current),
		...(calibration ? [queryLoadState(activity)] : []),
	]);
	const params = { workspaceSlug };
	const entries = practices.data ?? [];
	const ids = new Map(entries.map(({ slug, id }) => [slug, id]));
	const overview = current.data;
	function body() {
		if (load.status === "error") {
			return (
				<QueryErrorAlert
					title="We could not load practice results"
					error={load.error}
					pending={load.pending}
					onRetry={load.onRetry}
				/>
			);
		}
		if (load.status !== "ready" || !overview) {
			return <Skeleton className="h-48 w-full" />;
		}
		return calibration ? (
			<CalibrationChecks
				rows={entries
					.filter((p) => search.practiceId === undefined || p.id === search.practiceId)
					.map((p) => ({
						id: p.id,
						name: p.currentVersion.name ?? p.slug,
						kind: p.kind,
						activity: activity.data?.practices.find((row) => row.practiceId === p.id),
						counts: overview.practices.find((row) => row.practiceSlug === p.slug),
						test: (
							<Link
								to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
								params={{ workspaceSlug, practiceId: p.id, practiceTab: "tests" }}
								search={{ startTest: true, returnTo: href }}
							/>
						),
						versions: (
							<Link
								to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
								params={{ workspaceSlug, practiceId: p.id, practiceTab: "versions" }}
								search={{ returnTo: href }}
							/>
						),
					}))}
			/>
		) : (
			<PracticeCountsTable
				state={{ status: "ready", overview, stale: false }}
				workspaceSlug={workspaceSlug}
				practices={entries}
				scope={range === "all" ? {} : rangeScope(overview.from, overview.to.getTime() - 1)}
				practiceLink={(slug) => {
					const practiceId = ids.get(slug);
					return practiceId === undefined ? (
						<Link
							to="/w/$workspaceSlug/admin/practices/reviews/results"
							params={params}
							search={{ practiceSlug: slug }}
						/>
					) : (
						<Link
							to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
							params={{ workspaceSlug, practiceId }}
							search={{ returnTo: href }}
						/>
					);
				}}
			/>
		);
	}
	return (
		<PageLayout>
			<PageHeader
				title={calibration ? "Calibration" : "Results by practice"}
				back={
					<PageBackLink
						render={
							<Link
								to="/w/$workspaceSlug/practices"
								params={params}
								search={{ view: "workspace" }}
							/>
						}
					>
						Back to Practices
					</PageBackLink>
				}
				actions={
					<Button
						variant="outline"
						size="sm"
						render={
							<Link
								to={
									calibration
										? "/w/$workspaceSlug/practices/results"
										: "/w/$workspaceSlug/practices/calibration"
								}
								params={params}
								search={{ range }}
							/>
						}
					>
						{calibration ? "Results by practice" : "Calibration"}
					</Button>
				}
			/>
			<FilterToggle
				label="Period"
				value={range}
				options={REVIEW_RANGE_OPTIONS}
				onChange={(next) => {
					void setSearch((previous) => ({ ...previous, range: next }));
				}}
			/>
			{body()}
		</PageLayout>
	);
}
