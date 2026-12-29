import { Link } from "@tanstack/react-router";
import type { ReviewBucket, MentoringComment, MentoringDeliverySummary } from "@/api/types.gen";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import type { FeedbackSearch } from "@/areas/reviews/admin/practice-reviews/review-search";
import { ReviewItemLink } from "@/areas/reviews/admin/practice-reviews/ReviewItem";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { ReviewListRefresh } from "@/areas/reviews/admin/practice-reviews/ReviewListRefresh";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableHeader,
	TableHead,
	TableBody,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { toUtcDayParam } from "@/lib/date-range-search";
import { formatCalendarDate, formatUtcDayRange } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { commentStatus } from "./comment-status";

interface WorkCommentsProps {
	workspaceSlug: string;
	days: PanelState<{ buckets: ReviewBucket[] }>;
	onWeeksOpen: (open: boolean) => void;
	summary: PanelState<{ report: MentoringDeliverySummary }>;
	comments: PagedListState<MentoringComment>;
	search: Partial<FeedbackSearch>;
	onChange: (filters: Partial<FeedbackSearch>) => void;
}

const allComments = {
	failedComments: undefined,
	commentReason: undefined,
	postedFrom: undefined,
	postedTo: undefined,
};
const DAY = 86_400_000;

export function WorkComments({
	workspaceSlug,
	days,
	onWeeksOpen,
	summary,
	comments,
	search,
	onChange,
}: WorkCommentsProps) {
	const { failedComments, commentReason, postedFrom, postedTo } = search;
	const toCheck = failedComments === true || commentReason !== undefined;
	const dated = postedFrom !== undefined && postedTo !== undefined;
	const empty = dated ? "No comments on work match these filters" : "No comments on work yet";
	const report = summary.status === "ready" ? summary.report : undefined;
	const failures = report?.openFailures ?? [];
	const weeks = report ? [report.from.getTime() - 7 * DAY, report.from.getTime()] : [];
	const posted = new Map(report?.postedByDay.map(({ day, count }) => [toUtcDayParam(day), count]));
	return (
		<Section
			id="work-comments"
			title="Comments on work"
			actions={
				<InlineLink
					render={<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />}
				>
					Integrations
				</InlineLink>
			}
		>
			{summary.status === "loading" && <Skeleton className="h-12 w-full" />}
			{summary.status === "error" && (
				<QueryErrorAlert title="We could not load comment deliveries" {...summary} />
			)}
			{failures.length > 0 && (
				<ul className="space-y-2">
					{failures.map((failure) => (
						<li className="flex flex-wrap gap-2 text-sm" key={failure.reason}>
							<Button
								variant="link"
								onClick={() =>
									onChange({ ...allComments, failedComments: true, commentReason: failure.reason })
								}
							>
								{failure.description} ({formatNumber(failure.count)})
							</Button>
							<span className="text-muted-foreground">
								Oldest attempt on {formatCalendarDate(failure.oldestFailure)}
							</span>
						</li>
					))}
				</ul>
			)}
			{report && (
				<Collapsible onOpenChange={onWeeksOpen}>
					<CollapsibleSummary>Last two complete weeks</CollapsibleSummary>
					<CollapsibleContent>
						<Table
							aria-label="Feedback on work by week"
							className="max-sm:table-fixed max-sm:[&_td]:whitespace-normal max-sm:[&_th]:whitespace-normal"
						>
							<TableHeader>
								<TableRow>
									<TableHead scope="col">Delivery</TableHead>
									{weeks.map((start) => (
										<TableHead numeric key={start} scope="col">
											{formatUtcDayRange(new Date(start), new Date(start + 6 * DAY))}
										</TableHead>
									))}
								</TableRow>
							</TableHeader>
							<TableBody>
								{report.publicOutcomes.map((row) => (
									<TableRow key={row.state}>
										<TableCell>{definitionFor(DELIVERY_STATE_DEFS, row.state).label}</TableCell>
										{weeks.map((start, i) => (
											<TableCell key={start} numeric>
												<InlineLink
													render={
														<Link
															to="/w/$workspaceSlug/admin/practices/reviews/feedback"
															params={{ workspaceSlug }}
															search={{
																destination: ["ON_WORK"],
																state: [row.state],
																from: toUtcDayParam(new Date(start)),
																to: toUtcDayParam(new Date(start + 6 * DAY)),
																utcDates: true,
															}}
															hash="feedback-history"
														/>
													}
												>
													{formatNumber(i === 0 ? row.previousCount : row.currentCount)}
												</InlineLink>
											</TableCell>
										))}
									</TableRow>
								))}
								<TableRow>
									<TableCell>Comments posted</TableCell>
									{weeks.map((start) => (
										<TableCell numeric key={start}>
											<Button
												variant="link"
												onClick={() =>
													onChange({
														...allComments,
														postedFrom: toUtcDayParam(new Date(start)),
														postedTo: toUtcDayParam(new Date(start + 6 * DAY)),
													})
												}
											>
												{formatNumber(
													Array.from(
														{ length: 7 },
														(_, i) => posted.get(toUtcDayParam(new Date(start + i * DAY))) ?? 0,
													).reduce((a, b) => a + b, 0),
												)}
											</Button>
										</TableCell>
									))}
								</TableRow>
							</TableBody>
						</Table>
						{days.status === "loading" && <Skeleton className="h-24 w-full" />}
						{days.status === "error" && (
							<QueryErrorAlert title="We could not load daily reviews" {...days} />
						)}
						{days.status === "ready" && (
							<Table
								aria-label="Daily reviews, results and posted comments"
								className="max-sm:table-fixed max-sm:[&_th]:wrap-anywhere max-sm:[&_th]:whitespace-normal"
							>
								<TableHeader>
									<TableRow>
										<TableHead scope="col">Day</TableHead>
										<TableHead numeric scope="col">
											Reviews requested
										</TableHead>
										<TableHead numeric scope="col">
											Results recorded
										</TableHead>
										<TableHead numeric scope="col">
											Comments posted
										</TableHead>
									</TableRow>
								</TableHeader>
								<TableBody>
									{days.buckets.map((bucket) => {
										const date = toUtcDayParam(bucket.start);
										const count = posted.get(date) ?? 0;
										const scope = {
											from: date,
											to: date,
											utcDates: true as const,
											liveOnly: true as const,
										};
										return (
											<TableRow key={date}>
												<TableHead scope="row">{formatCalendarDate(bucket.start)}</TableHead>
												{(["reviews", "results"] as const).map((list) => {
													const total = bucket[list];
													return (
														<TableCell numeric key={list}>
															{total === null ? (
																"—"
															) : (
																<InlineLink
																	render={
																		<ReviewListLink
																			workspaceSlug={workspaceSlug}
																			destination={{ list, search: scope }}
																		/>
																	}
																>
																	{formatNumber(total)}
																</InlineLink>
															)}
														</TableCell>
													);
												})}
												<TableCell numeric>
													{count === 0 ? (
														"0"
													) : (
														<Button
															variant="link"
															aria-label={`${formatNumber(count)} comments posted on ${formatCalendarDate(bucket.start)}`}
															onClick={() =>
																onChange({ ...allComments, postedFrom: date, postedTo: date })
															}
														>
															{formatNumber(count)}
														</Button>
													)}
												</TableCell>
											</TableRow>
										);
									})}
								</TableBody>
							</Table>
						)}
					</CollapsibleContent>
				</Collapsible>
			)}
			<div className="flex flex-wrap items-center gap-2">
				<FilterToggle
					label="Comment delivery"
					options={[
						{ value: "ALL", label: "All comments" },
						{ value: "FAILED", label: "To check" },
					]}
					value={toCheck ? "FAILED" : "ALL"}
					onChange={(value) =>
						onChange({
							commentReason: undefined,
							failedComments: value === "FAILED" ? true : undefined,
						})
					}
				/>
				{commentReason !== undefined && (
					<span className="text-sm">
						{failures.find((f) => f.reason === commentReason)?.description ??
							"Selected delivery problem"}{" "}
						<Button
							type="button"
							variant="link"
							size="inline"
							onClick={() => onChange({ commentReason: undefined, failedComments: true })}
						>
							Clear reason
						</Button>
					</span>
				)}
				{dated && (
					<span className="text-sm">
						Posted {formatUtcDayRange(new Date(postedFrom), new Date(postedTo))}{" "}
						<Button
							type="button"
							variant="link"
							size="inline"
							onClick={() => onChange({ postedFrom: undefined, postedTo: undefined })}
						>
							Clear date
						</Button>
					</span>
				)}
			</div>
			{comments.status === "loading" && <Skeleton className="h-24 w-full" />}
			{comments.status === "error" && (
				<QueryErrorAlert title="We could not load comments" {...comments} />
			)}
			{comments.status === "ready" && (
				<>
					<ReviewListRefresh failure={comments.refreshFailure} noun="comments" />
					{comments.rows.length === 0 ? (
						<p className="text-sm text-muted-foreground">
							{toCheck ? "No comments to check on work" : empty}
						</p>
					) : (
						<>
							<Table aria-label="Comments on work" bordered>
								<TableHeader className="max-md:sr-only">
									<TableRow>
										{["Posted", "Work", "Delivery", "Feedback"].map((label) => (
											<TableHead key={label} scope="col">
												{label}
											</TableHead>
										))}
									</TableRow>
								</TableHeader>
								<TableBody>
									{comments.rows.map((comment) => (
										<TableRow
											key={comment.id}
											className="max-md:grid max-md:grid-cols-2 max-md:items-center max-md:[&>td]:whitespace-normal max-md:[&>td:nth-child(even)]:text-end"
										>
											<TableCell className="max-md:text-xs max-md:text-muted-foreground">
												{comment.postedAt ? formatCalendarDate(comment.postedAt) : "—"}
											</TableCell>
											<TableCell>
												<ReviewItemLink item={comment.item ?? undefined} />
											</TableCell>
											<TableCell>
												<StatusBadge def={commentStatus(comment.state)} />
											</TableCell>
											<TableCell>
												<InlineLink
													render={
														<DetailStackLink entry={feedbackLevel(comment.feedbackId)} single />
													}
												>
													Open feedback
												</InlineLink>
											</TableCell>
										</TableRow>
									))}
								</TableBody>
							</Table>
							<LoadMore {...comments} items="more comments" loadOnPress />
						</>
					)}
				</>
			)}
		</Section>
	);
}
