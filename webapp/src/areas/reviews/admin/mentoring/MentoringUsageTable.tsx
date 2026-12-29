import { useState } from "react";

import type { MentoringUsage, MentoringUsageRow, MentoringUsageTotal } from "@/api/types.gen";
import { cost } from "@/areas/reviews/admin/overview/resource-figures";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	Table,
	TableHeader,
	TableHead,
	TableBody,
	TableCell,
	TableRow,
	TableFooter,
	TableSkeleton,
} from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatCalendarDate, formatDayTime } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

const PAGE_SIZE = 10;
const title = "Mentoring usage";

export function MentoringUsageTable({ state }: { state: PanelState<MentoringUsage> }) {
	const now = new Date(useNow());
	const [limit, setLimit] = useState(PAGE_SIZE);
	const rows = state.status === "ready" ? state.rows : [];
	const people = rows.filter((row) => row.person != null);
	const others = rows.filter((row) => row.person == null);
	const empty = state.status === "ready" && rows.length === 0;
	function usageRow(label: string, values: MentoringUsageRow | MentoringUsageTotal, key: string) {
		const tokens = values.tokens === 0 && values.unmeasured > 0 ? "—" : formatNumber(values.tokens);
		return (
			<TableRow
				variant="static"
				key={key}
				className="max-md:grid max-md:grid-cols-2 max-md:items-baseline max-md:[&>td]:whitespace-normal"
			>
				<TableHead
					scope="row"
					variant="body"
					data-agent-hidden
					className="wrap-anywhere md:max-w-60"
				>
					{label}
				</TableHead>
				<TableCell numeric className="max-md:row-start-2 max-md:text-start">
					<span className="me-1 text-muted-foreground md:hidden">Runs</span>
					{formatNumber(values.runs)}
				</TableCell>
				<TableCell numeric className="max-md:row-start-2">
					<span className="me-1 text-muted-foreground md:hidden">Tokens</span>
					{tokens}
				</TableCell>
				<TableCell numeric className="max-md:col-start-2 max-md:row-start-1">
					<span className="me-1 text-muted-foreground md:hidden">Cost</span>
					{cost([values])}
				</TableCell>
				<TableCell className="text-end max-md:col-span-2 max-md:text-start max-md:text-xs max-md:text-muted-foreground">
					{"lastRun" in values && (
						<>
							<span className="me-1 md:hidden">Last run</span>
							{values.afterReview ? (
								<time dateTime={values.lastRun.toISOString().slice(0, 10)}>
									{formatCalendarDate(values.lastRun)}
								</time>
							) : (
								<time dateTime={values.lastRun.toISOString()}>
									{formatDayTime(values.lastRun, now)}
								</time>
							)}
						</>
					)}
				</TableCell>
			</TableRow>
		);
	}
	return (
		<Section
			title={title}
			foldKey="mentoring-conversations:usage"
			description={
				state.status === "ready" && state.partialHistory
					? "Usage records don’t cover the full period. Totals exclude earlier activity."
					: undefined
			}
		>
			{state.status === "error" && (
				<QueryErrorAlert
					title="Couldn’t load mentoring usage"
					retrySubject="mentoring usage"
					{...state}
				/>
			)}
			{empty && <EmptyState headingLevel={3} title="No usage recorded for this period" />}
			{state.status !== "error" && !empty && (
				<>
					<Table aria-label={title} bordered aria-busy={state.status === "loading"}>
						<TableHeader className="max-md:sr-only">
							<TableRow variant="static">
								<TableHead scope="col">Person</TableHead>
								<TableHead scope="col" numeric>
									Runs
								</TableHead>
								<TableHead scope="col" numeric>
									Tokens
								</TableHead>
								<TableHead scope="col" numeric>
									Cost
								</TableHead>
								<TableHead scope="col" className="text-end">
									Last run
								</TableHead>
							</TableRow>
						</TableHeader>
						{state.status === "loading" ? (
							<TableSkeleton rows={3} columns={["w-24", "w-8", "w-12", "w-12", "w-24"]} />
						) : (
							<>
								<TableBody>
									{people
										.slice(0, limit)
										.map((row, index) =>
											usageRow(row.person ?? "Unknown account", row, `person-${index}`),
										)}
									{others.map((row) =>
										usageRow(
											row.afterReview ? "After a review" : "Unknown account",
											row,
											row.afterReview ? "review" : "unknown",
										),
									)}
								</TableBody>
								<TableFooter>{usageRow("Total", state.total, "total")}</TableFooter>
							</>
						)}
					</Table>
					<LoadMore
						loadOnPress
						items="more people"
						hasMore={people.length > limit}
						onLoadMore={() => setLimit(limit + PAGE_SIZE)}
					/>
				</>
			)}
		</Section>
	);
}
