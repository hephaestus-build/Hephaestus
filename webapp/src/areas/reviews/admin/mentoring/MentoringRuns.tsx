import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { MessageSquareIcon } from "lucide-react";
import type { MentoringRun, MentoringUsage } from "@/api/types.gen";
import { runSlots } from "@/areas/reviews/admin/overview/run-outcomes";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	REVIEW_RANGE_OPTIONS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { ReviewListRefresh } from "@/areas/reviews/admin/practice-reviews/ReviewListRefresh";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { LineTabCount } from "@/components/patterns/details/LineTabsRail";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Field, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Select, SelectTrigger, SelectValue, SelectContent } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableHeader,
	TableHead,
	TableBody,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { durationBetween, formatDayTime } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { MentoringUsageTable } from "./MentoringUsageTable";

const sources = [
	{ value: "ALL", label: "All sources" },
	{ value: "MESSAGE", label: "From a message" },
	{ value: "REVIEW", label: "After a review" },
];
const outcomes = runSlots([]).map(({ key, def, label }) => ({
	value: key,
	def,
	label: label.charAt(0).toUpperCase() + label.slice(1),
}));

export interface RunFilters {
	range: ReviewRange;
	source?: string;
	status?: string;
}

interface MentoringRunsProps {
	workspaceSlug: string;
	filters: RunFilters;
	onChange: (filters: RunFilters) => void;
	state: PagedListState<MentoringRun>;
	usage: PanelState<MentoringUsage>;
}

export function MentoringRuns({ usage, ...props }: MentoringRunsProps) {
	const { filters, state, onChange } = props;
	return (
		<>
			<RangeControls
				options={REVIEW_RANGE_OPTIONS}
				range={filters.range}
				updating={state.status === "loading"}
				onRangeChange={(range) => onChange({ ...filters, range })}
			/>
			<MentoringUsageTable key={filters.range} state={usage} />
			<RunList {...props} />
		</>
	);
}

function RunList({ workspaceSlug, filters, onChange, state }: Omit<MentoringRunsProps, "usage">) {
	const now = new Date(useNow());
	const total = state.status === "ready" ? state.total : undefined;
	return (
		<Section
			title={
				<>
					Conversations
					<LineTabCount count={total} />
				</>
			}
		>
			<div className="flex flex-wrap gap-3">
				<Field orientation="horizontal" className="w-auto flex-wrap">
					<FieldLabel>Source</FieldLabel>
					<Select
						items={sources}
						value={filters.source ?? "ALL"}
						onValueChange={(source) =>
							onChange({
								...filters,
								source: source === null || source === "ALL" ? undefined : source,
							})
						}
					>
						<SelectTrigger>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="Source" />
					</Select>
				</Field>
				<Field orientation="horizontal" className="w-auto flex-wrap">
					<FieldLabel>State</FieldLabel>
					<Select
						items={[{ value: "ALL", label: "All states" }, ...outcomes]}
						value={filters.status ?? "ALL"}
						onValueChange={(status) =>
							onChange({
								...filters,
								status: status === null || status === "ALL" ? undefined : status,
							})
						}
					>
						<SelectTrigger>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="State" />
					</Select>
				</Field>
			</div>
			{state.status === "loading" && (
				<div role="region" aria-label="Loading runs" aria-busy="true">
					<Skeleton className="h-36 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load mentoring runs" {...state} />
			)}
			{state.status === "ready" && (
				<ReviewListRefresh failure={state.refreshFailure} noun="mentoring runs" />
			)}
			{state.status === "ready" &&
				(state.rows.length === 0 ? (
					<EmptyState
						headingLevel={3}
						title="No runs match these filters"
						icon={<MessageSquareIcon />}
					/>
				) : (
					<>
						<Table aria-label="Mentoring runs" bordered>
							<TableHeader className="max-lg:sr-only">
								<TableRow>
									{["Person", "Source", "State", "Requested", "Duration", "Model", "Cost"].map(
										(label) => (
											<TableHead
												scope="col"
												key={label}
												numeric={label === "Cost" || label === "Duration"}
											>
												{label}
											</TableHead>
										),
									)}
								</TableRow>
							</TableHeader>
							<TableBody>
								{state.rows.map((row) => {
									const outcome = outcomes.find((item) => item.value === row.status);
									const end = row.endedAt ?? now;
									return (
										<TableRow
											key={row.id}
											className="max-lg:grid max-lg:grid-cols-2 max-lg:items-center max-lg:[&>td]:whitespace-normal"
										>
											<TableCell
												data-agent-hidden
												className="font-medium wrap-anywhere lg:max-w-56 lg:whitespace-normal"
											>
												{row.participant ?? "No person recorded"}
											</TableCell>
											<TableCell className="max-lg:row-start-2">
												{row.source === "REVIEW" && row.reviewId !== undefined ? (
													<InlineLink
														render={
															<Link
																to="/w/$workspaceSlug/admin/practices/reviews"
																params={{ workspaceSlug }}
																search={{ detail: [detailStackKey(reviewLevel(row.reviewId))] }}
															/>
														}
													>
														After a review
													</InlineLink>
												) : (
													(sources.find((source) => source.value === row.source)?.label ??
													"Unknown")
												)}
											</TableCell>
											<TableCell className="max-lg:col-start-2 max-lg:row-start-1 max-lg:text-end">
												{outcome ? (
													<StatusBadge def={{ ...outcome.def, label: outcome.label }} />
												) : (
													"Unknown"
												)}
											</TableCell>
											<TableCell className="max-lg:text-end max-lg:text-xs max-lg:text-muted-foreground">
												<time dateTime={row.createdAt.toISOString()}>
													{formatDayTime(row.createdAt, now)}
												</time>
											</TableCell>
											<TableCell
												numeric
												className={cn(
													"max-lg:text-start max-lg:text-xs",
													!row.startedAt && "max-lg:hidden",
												)}
											>
												<span className="me-1 text-muted-foreground lg:hidden">Duration</span>{" "}
												{row.startedAt ? durationBetween(row.startedAt, end) : "—"}
											</TableCell>
											<TableCell
												className={cn(
													"wrap-anywhere whitespace-normal max-lg:col-span-2 max-lg:row-start-4 max-lg:text-xs max-lg:text-muted-foreground lg:max-w-56",
													row.models == null && "max-lg:hidden",
												)}
											>
												{row.models ?? "—"}
											</TableCell>
											<TableCell
												numeric
												className={cn(
													"max-lg:col-start-2 max-lg:text-xs",
													row.cost == null && "max-lg:hidden",
												)}
											>
												<span className="me-1 text-muted-foreground lg:hidden">Cost</span>{" "}
												{row.cost == null ? "—" : formatCostUsd(row.cost)}
											</TableCell>
										</TableRow>
									);
								})}
							</TableBody>
						</Table>
						<LoadMore {...state} items="earlier runs" loadOnPress />
					</>
				))}
		</Section>
	);
}
