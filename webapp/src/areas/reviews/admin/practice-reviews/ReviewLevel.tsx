import { Link, useRouter } from "@tanstack/react-router";
import { cn } from "cn";
import { Fragment, use, type ReactNode, Suspense } from "react";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";

import type {
	FeedbackCheck,
	ReviewDetail,
	ReviewJob,
	ReviewResultCounts,
	ReviewCalls as CallJournal,
	Trial,
	ReviewTrace,
	ReviewUsage,
} from "@/api/types.gen";
import { FeedbackChecks } from "@/areas/reviews/practice-trace/FeedbackChecks";
import {
	FOUND_BY_DESCRIPTIONS,
	FOUND_BY_LABELS,
} from "@/areas/reviews/practice-trace/trace-format";
import type {
	FileCoverageState,
	FileCoverageTreeProps,
} from "@/areas/reviews/review-coverage/FileCoverageTree";
import {
	PERSONAL_OUTCOMES,
	PERSONAL_CALLS,
	showsTimes,
	withheldContentWords,
} from "@/areas/reviews/vocabulary/review-content-state";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackAnchors } from "@/components/patterns/details/drawer/DetailStackAnchors";
import { Section } from "@/components/patterns/page/Section";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	definitionFor,
	type StatusDef,
	statusToneClass,
} from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	isActiveReview,
	partialReviewScope,
	REVIEW_JOB_PROCESSING_DEFS,
	REVIEW_JOB_STATUS_DEFS,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	reviewProgressWords,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";
import { buttonVariants } from "@/components/ui/button";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import { useNow } from "@/hooks/use-now";
import { PracticeTestResult } from "@/integrations/citations/PracticeTestResult";
import { refText } from "@/integrations/items/sentence";
import { durationBetween, durationText } from "@/lib/dates";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";
import { formatOptionalNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { ReviewPageWorkspace, ReviewRecordLink } from "./ReviewRecordLink";

import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemReference } from "@/integrations/items/ItemReference";
import { firstStartedAt } from "./job-utils";
import { levelFoldKey } from "./level-folds";
import { LevelBodySkeleton } from "./LevelBodySkeleton";
import {
	type SheetEvent,
	ReviewActor,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
	type TechnicalFact,
} from "./RecordSheet";
import { REQUEST_BLOCKED, RequestReviewAction } from "./RequestReviewAction";
import { itemLevel, resultLevel } from "./review-levels";
import { feedbackSlots, type ReviewListTarget } from "./review-outcomes";
import { neverStarted } from "./review-practices";
import { isLongWait } from "./review-queue";
import {
	attemptCostText,
	attemptUsageText,
	costText,
	inputFromCacheText,
	reviewCacheUsage,
} from "./review-usage";
import { ReviewActions, type ReviewActionsProps } from "./ReviewActions";
import { ReviewStatusMark } from "./ReviewBadges";
import { ReviewCalls, type ReviewCallsProps } from "./ReviewCalls";
import { ReviewLevelHeader } from "./ReviewLevelHeader";
import { ReviewListLink } from "./ReviewListLink";
import { ReviewPracticeList } from "./ReviewPracticeList";

export interface ReviewLevelProps {
	workspaceSlug: string;
	nested?: boolean;
	path?: LevelPath;
	review: PanelState<{ review: ReviewDetail }>;
	/** Set when the latest read failed, so the sheet shows the last known state and says so. */
	refreshFailure?: RefreshFailure;
	eventLabel: (name: string) => string;
	feedbackChecks?: PanelState<{ checks: FeedbackCheck[] }>;
	/** Why the review posted nothing on the work, where all of its feedback for the work was withheld. */
	nothingPosted?: string;
	cancellation: ReviewActionsProps;
	/** Asks for a new review of the same work; omitted where the work cannot be reviewed on demand. */
	onRequestReview?: () => void;
	requestingReview?: boolean;
	/** Why no review can be asked for now, such as another review of the work queued or running. */
	requestBlocked?: string;
	/**
	 * The answer to the last ask, drawn by the route: why it started nothing, or the way to the review
	 * it created. This review stays as it is either way.
	 */
	requestOutcome?: ReactNode;
	/** What each observation says and the feedback that rests on it, in the list of practices. */
	trace?: PanelState<{ trace: ReviewTrace }>;
	trial?: Pick<Trial, "outcome" | "outcomeRemoved" | "withheldReason">;
	/** The calls that the review recorded. */
	calls?: PanelState<{ journal: CallJournal }>;
	callDetail?: ReviewCallsProps["detail"];
	/** Which files each practice covered; each observation opens over this review. */
	coverage?: FileCoverageState;
}

function kindLabel(review: ReviewDetail): string {
	const { reference } = review.item;
	return isVisibleReference(reference)
		? `Review of the ${reference.noun.one}`
		: "Review of the work";
}

export const JOBS_EXPIRED = "Details of its jobs are no longer available.";

/** "9 min" between two times, or undefined while either is missing or they are out of order. */
function between(from: Date | null | undefined, to: Date | null | undefined): string | undefined {
	return from === null ||
		from === undefined ||
		to === null ||
		to === undefined ||
		to.getTime() < from.getTime()
		? undefined
		: durationText((to.getTime() - from.getTime()) / 1000);
}

/** Attempts count from 0 on the wire; people count from 1. */
function attemptLabel(attempt: number): string {
	return `Attempt ${attempt + 1}`;
}

export function reviewNow(review: ReviewDetail, now: Date): string | undefined {
	if (neverStarted(review)) {
		// The times of a hidden review are UTC days, which hold no length.
		const waited = showsTimes(review.contentState) ? between(review.createdAt, now) : undefined;
		return waited === undefined
			? undefined
			: `${withLongWait(`It has waited ${waited} in the queue so far`, review.createdAt, now)}.`;
	}
	if (review.status === "PARTIAL") {
		return partialReviewScope(review.kind);
	}
	// The sentence names results, so a feedback count alone does not earn it.
	if (
		(review.status === "FAILED" || review.status === "CANCELLED") &&
		review.results !== null &&
		hasResults(review.results)
	) {
		return "Observations recorded before it stopped remain in this review.";
	}
	return undefined;
}

export function ReviewLevel({
	workspaceSlug,
	nested,
	path,
	review: state,
	refreshFailure,
	eventLabel,
	feedbackChecks,
	nothingPosted,
	cancellation,
	onRequestReview,
	requestingReview = false,
	requestBlocked,
	requestOutcome,
	trial,
	trace,
	calls,
	callDetail,
	coverage,
}: ReviewLevelProps) {
	const review = state.status === "ready" ? state.review : undefined;
	const Body = path === undefined ? "div" : DrawerBody;
	const Footer = path === undefined ? "div" : DrawerFooter;
	const title = review && <ItemReference to={review.item.reference} level="rich" />;
	const chips = review && <ReviewStatusLine review={review} />;
	const header =
		path === undefined ? (
			<div className="grid min-w-0 gap-2">
				<h2 className="text-lg font-semibold">{title}</h2>
				{chips}
			</div>
		) : (
			<ReviewLevelHeader
				nested={nested}
				path={path}
				kind="review"
				loading={state.status === "loading"}
				chips={chips}
				title={title}
			/>
		);
	if (review === undefined) {
		return (
			<>
				{header}
				<Body className="flex flex-col gap-8 pt-2">
					{state.status === "error" ? (
						<>
							{/* A read that fails after an ask still leaves its answer, and the way to its review. */}
							{requestOutcome}
							<QueryErrorAlert
								error={state.error}
								title="We could not load this review"
								pending={state.pending}
								onRetry={state.onRetry}
							/>
						</>
					) : (
						<LevelBodySkeleton />
					)}
				</Body>
			</>
		);
	}
	const cancellable = isActiveReview(review.status);
	return (
		<ReviewPageWorkspace value={path === undefined ? workspaceSlug : undefined}>
			{header}
			<Body className="flex flex-col gap-8 pt-2">
				{refreshFailure !== undefined && (
					<QueryErrorAlert
						title="We could not refresh this review. It shows the last known state."
						{...refreshFailure}
					/>
				)}
				{requestOutcome}
				{review.live.feedbackWriting === "FAILED" && (
					<p role="status">No feedback was written for this review.</p>
				)}
				<SectionStack>
					<SheetSection
						part="details"
						title={review.origin === "TRIAL" ? "Practice test" : "Results"}
						foldKey={levelFoldKey("review", "practices")}
					>
						{review.origin === "TRIAL" ? (
							<div className="space-y-2 text-sm wrap-anywhere" data-agent-hidden="">
								<p>This was a test of a practice.</p>
								{trial?.outcome &&
									!trial.outcomeRemoved &&
									trial.withheldReason === undefined &&
									review.contentState === "SHOWN" && (
										<>
											<p className="font-medium">{review.practices[0]?.practiceName}</p>
											<PracticeTestResult outcome={trial.outcome} />
										</>
									)}
							</div>
						) : (
							<ReviewPracticeList workspaceSlug={workspaceSlug} review={review} trace={trace} />
						)}
						{review.audience !== "PERSONAL" &&
							review.runs.map((run) => (
								<InlineLink
									key={run.run}
									render={
										<Link
											to="/w/$workspaceSlug/admin/runs/$reviewId/$run"
											params={{ workspaceSlug, reviewId: review.id, run: run.run }}
										/>
									}
								>
									{review.runs.length === 1 ? "Open Run" : `Open Run · ${run.workflow ?? "Review"}`}
								</InlineLink>
							))}
					</SheetSection>
					<SheetSection part="what" foldKey={levelFoldKey("review", "what")}>
						<ReviewWhat
							workspaceSlug={workspaceSlug}
							review={review}
							eventLabel={eventLabel}
							nothingPosted={nothingPosted}
						/>
					</SheetSection>
					<SheetSection part="state" foldKey={levelFoldKey("review", "state")}>
						<ReviewHistory
							review={review}
							trace={trace?.status === "ready" ? trace.trace : undefined}
						/>
					</SheetSection>

					{review.audience === "PERSONAL" ? (
						<Section level={3} size="lg" title="Review calls" description={PERSONAL_CALLS} />
					) : (
						calls !== undefined && (
							<ReviewCalls
								state={calls}
								foldKey={levelFoldKey("review", "calls")}
								detail={callDetail}
								names={{
									people: {},
									practices: Object.fromEntries(
										review.practices.map(({ practiceSlug, practiceName }) => [
											practiceSlug,
											practiceName,
										]),
									),
								}}
							/>
						)
					)}
					{coverage !== undefined && <ReviewFiles state={coverage} />}
					{feedbackChecks !== undefined && <ReviewFeedbackChecks state={feedbackChecks} />}
					<SheetTechnical
						facts={technicalFacts(workspaceSlug, review)}
						foldKey={levelFoldKey("review", "technical")}
					>
						{review.audience !== "PERSONAL" && (
							<ReviewJobs jobs={review.runtime?.jobs} times={showsTimes(review.contentState)} />
						)}
						<GeneratedPaths review={review} />
					</SheetTechnical>
				</SectionStack>
			</Body>
			{(cancellable || onRequestReview !== undefined) && (
				<Footer>
					{cancellable && <ReviewActions {...cancellation} />}
					{/* While this review still runs, another would only be coalesced into it. */}
					{!cancellable && onRequestReview !== undefined && (
						<RequestReviewAction
							label="Request another review"
							request={{
								work: refText(review.item.reference, "short"),
								onRequest: onRequestReview,
								requesting: requestingReview,
								blocked: isAvailableReference(review.item.reference)
									? requestBlocked
									: REQUEST_BLOCKED.noWork,
							}}
						/>
					)}
				</Footer>
			)}
		</ReviewPageWorkspace>
	);
}

/**
 * The review's own figure is its time from request to finish. Only that interval survives every
 * attempt; a run time would leave out the attempts before the latest.
 */
function ReviewStatusLine({ review }: { review: ReviewDetail }) {
	const started = firstStartedAt(review.runtime);
	const utcDay = !showsTimes(review.contentState);
	let at: { label: string; date: Date; utcDay: boolean } = {
		label: "asked for",
		date: review.createdAt,
		utcDay,
	};
	if (review.completedAt !== null) {
		at = { label: "finished", date: review.completedAt, utcDay };
	} else if (started !== undefined) {
		at = { label: "started", date: started, utcDay };
	}
	// Days hold no duration.
	const elapsed = utcDay ? undefined : between(review.createdAt, review.completedAt);
	return (
		<SheetStatusLine
			status={
				<ReviewStatusMark
					def={shownReviewStatusDef(
						REVIEW_STATUS_DEFS,
						review.status,
						review.progress,
						review.feedbackAfterReview,
					)}
				/>
			}
			figure={statusFigure(review.progress, elapsed)}
			at={at}
		/>
	);
}

/** How far a review got while it runs, and its time from request: whichever of the two is known. */
function statusFigure(
	progress: ReviewDetail["progress"],
	elapsed: string | undefined,
): string | undefined {
	const parts = [
		reviewProgressWords(progress),
		elapsed === undefined ? undefined : `${elapsed} from request`,
	];
	const known = parts.filter((part) => part !== undefined);
	return known.length === 0 ? undefined : known.join(" · ");
}

const RESULT_OUTCOMES = [
	["MET", "met"],
	["NOT_MET", "notMet"],
	["DOES_NOT_APPLY", "doesNotApply"],
	["COULD_NOT_DETERMINE", "couldNotDetermine"],
] as const satisfies readonly (readonly [Outcome, keyof ReviewResultCounts])[];

function hasResults(counts: ReviewResultCounts): boolean {
	return RESULT_OUTCOMES.some(([, key]) => counts[key] > 0);
}

/**
 * One count, marked with its registry's icon, that opens a list at exactly the rows it counts. The
 * icon only repeats the word beside it.
 */
function CountLink({
	workspaceSlug,
	def,
	text,
	destination,
}: {
	workspaceSlug: string;
	def: StatusDef;
	text: string;
	destination: ReviewListTarget;
}) {
	const Icon = def.icon;
	return (
		<span className="inline-flex items-center gap-1 whitespace-nowrap">
			<Icon aria-hidden className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))} />
			<InlineLink
				tone="count"
				render={<ReviewListLink workspaceSlug={workspaceSlug} destination={destination} />}
			>
				{text}
			</InlineLink>
		</span>
	);
}

/**
 * The review's results by outcome, each opening the Observations tab at exactly those observations. Problems
 * sit under Not met results and are not counted here: the link opens them without a figure the sheet
 * does not hold.
 */
function ResultCountLinks({
	workspaceSlug,
	reviewId,
	counts,
}: {
	workspaceSlug: string;
	reviewId: string;
	counts: ReviewResultCounts;
}) {
	const counted = RESULT_OUTCOMES.filter(([, key]) => counts[key] > 0);
	if (counted.length === 0) {
		return "None available";
	}
	return (
		// One flex row, so the counts with their icons, the commas, the dot and the link share one middle line.
		<span className="inline-flex flex-wrap items-center gap-x-1.5 gap-y-0.5">
			{counted.map(([outcome, key], index) => {
				const text = `${String(counts[key])} ${definitionFor(OUTCOME_DEFS, outcome).label.toLowerCase()}`;
				return (
					<span key={outcome} className="inline-flex items-center">
						<CountLink
							workspaceSlug={workspaceSlug}
							def={definitionFor(OUTCOME_DEFS, outcome)}
							text={text}
							destination={{ list: "results", search: { reviewId, outcome: [outcome] } }}
						/>
						{index < counted.length - 1 && ", "}
					</span>
				);
			})}
			{counts.notMet > 0 && (
				// The dot and the link wrap together, so a dot never ends a line on its own.
				<span className="inline-flex items-center gap-x-1.5">
					<DotSeparator />
					<InlineLink
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: "problems", search: { reviewId } }}
							/>
						}
					>
						View problems
					</InlineLink>
				</span>
			)}
		</span>
	);
}

/** The review's feedback by delivery family, each opening the Feedback tab at exactly those. */
function FeedbackCountLinks({
	workspaceSlug,
	review,
}: {
	workspaceSlug: string;
	review: ReviewDetail;
}) {
	// An empty scope still names each family's states; the review narrows them to its own feedback.
	const counted = feedbackSlots(review.feedback, {}).filter((slot) => slot.count > 0);
	if (counted.length === 0) {
		return "None available";
	}
	return (
		<span>
			{counted.map((slot, index) => (
				<Fragment key={slot.key}>
					{index > 0 && ", "}
					{slot.target?.list === "feedback" && (
						<CountLink
							workspaceSlug={workspaceSlug}
							def={slot.def}
							text={`${String(slot.count)} ${slot.label}`}
							destination={{
								list: "feedback",
								search: { ...slot.target.search, reviewId: review.id },
							}}
						/>
					)}
				</Fragment>
			))}
		</span>
	);
}

function ReviewWhat({
	workspaceSlug,
	review,
	eventLabel,
	nothingPosted,
}: {
	workspaceSlug: string;
	review: ReviewDetail;
	eventLabel: (name: string) => string;
	nothingPosted: string | undefined;
}) {
	const origin = definitionFor(REVIEW_ORIGIN_DEFS, review.origin);
	const event = review.startedBy;
	const workFeedback = feedbackSentence(review.feedbackAfterReview, "work", nothingPosted);
	return (
		<DescriptionList variant="grid">
			<DescriptionListRow label="Kind">{kindLabel(review)}</DescriptionListRow>
			{review.kind !== "SCAN" && (
				<DescriptionListRow label="Reviewed work">
					<InlineLink render={<ReviewRecordLink entry={itemLevel(review.item.id)} single />}>
						See every review of this work
					</InlineLink>
				</DescriptionListRow>
			)}
			<DescriptionListRow label="Started by">
				<span className="space-y-0.5">
					<span className="block" title={origin.description}>
						{origin.label}
					</span>
					{review.requestedBy !== null && (
						<span className="block text-muted-foreground">
							<ReviewActor account={review.requestedBy} />
						</span>
					)}
					{event !== null && (
						<span className="block text-muted-foreground">
							{eventLabel(event.name)} · <ReviewDayTime at={event.occurredAt} /> ·{" "}
							<span title={FOUND_BY_DESCRIPTIONS[event.foundBy]}>
								{FOUND_BY_LABELS[event.foundBy]}
							</span>
						</span>
					)}
				</span>
			</DescriptionListRow>
			{review.origin !== "TRIAL" && (
				<DescriptionListRow label="Observations">
					{review.results === null ? (
						<span className="text-muted-foreground">
							{withheldContentWords(review.contentState) ?? PERSONAL_OUTCOMES}
						</span>
					) : (
						<ResultCountLinks
							workspaceSlug={workspaceSlug}
							reviewId={review.id}
							counts={review.results}
						/>
					)}
				</DescriptionListRow>
			)}
			{review.kind !== "SCAN" && (
				<DescriptionListRow label="Feedback">
					<span className="space-y-0.5">
						<span className="block">
							<FeedbackCountLinks workspaceSlug={workspaceSlug} review={review} />
						</span>
						{workFeedback !== undefined && (
							<span className="block text-muted-foreground">{workFeedback}</span>
						)}
					</span>
				</DescriptionListRow>
			)}
			{review.kind === "SCAN" && review.contentState === "SHOWN" && (
				<DescriptionListRow label="Report">
					<Link
						to="/w/$workspaceSlug/admin/practices/reviews/$reviewId/report"
						params={{ workspaceSlug, reviewId: review.id }}
						className={buttonVariants({ variant: "link", size: "inline" })}
					>
						Open the report
					</Link>
				</DescriptionListRow>
			)}
		</DescriptionList>
	);
}

function ReviewHistory({
	review,
	trace,
}: {
	review: ReviewDetail;
	trace: ReviewTrace | undefined;
}) {
	const now = useNow();
	return (
		<SheetHistory events={reviewHistory(review, trace)} now={reviewNow(review, new Date(now))} />
	);
}

function withLongWait(text: string, from: Date, to: Date): string {
	return isLongWait(from, to) ? `${text}, a long wait` : text;
}

export function reviewHistory(review: ReviewDetail, trace?: ReviewTrace): SheetEvent[] {
	// A HIDDEN review's times are its UTC days: each event names its day, and no wait or run time.
	const utcDay = !showsTimes(review.contentState);
	const span = (from: Date | null | undefined, to: Date | null | undefined) =>
		utcDay ? undefined : between(from, to);
	// A wait of half an hour or more is said, so a reader sees where the time went.
	const wait = (from: Date | null | undefined, to: Date, after: (length: string) => string) => {
		const length = span(from, to);
		return length === undefined || from == null ? undefined : withLongWait(after(length), from, to);
	};
	const events: SheetEvent[] = [
		{
			key: "asked",
			at: review.createdAt,
			title: "Asked for",
			detail: wait(
				review.startedBy?.occurredAt,
				review.createdAt,
				(length) => `${length} after the event that started it`,
			),
			utcDay,
		},
	];
	const jobs = review.runtime?.jobs ?? [];
	const started = firstStartedAt(review.runtime);
	if (started !== undefined) {
		events.push({
			key: "started",
			at: started,
			title: "Started",
			detail: wait(review.createdAt, started, (length) => `after ${length} in the queue`),
			utcDay,
		});
	}
	// A later attempt's queue runs from when that attempt became available, not from the request.
	for (const job of jobs.filter((entry) => entry.attempt > 0)) {
		if (job.startedAt !== null) {
			const queued = wait(
				job.availableAt,
				job.startedAt,
				(length) => `, after ${length} in the queue`,
			);
			events.push({
				key: `attempt-${job.id}`,
				utcDay,
				at: job.startedAt,
				title: "Latest attempt started",
				detail: `${attemptLabel(job.attempt)}${queued ?? ""}.${started === undefined ? " When the review first started is no longer recorded." : ""}`,
			});
		} else if (job.status === "QUEUED") {
			events.push({
				key: `retry-${job.id}`,
				utcDay,
				at: job.availableAt,
				title: "Retry due",
				detail: `${attemptLabel(job.attempt)} waits until then after an earlier attempt ended.`,
			});
		}
	}
	if (review.completedAt !== null) {
		const elapsed = span(review.createdAt, review.completedAt);
		events.push({
			key: "ended",
			utcDay,
			at: review.completedAt,
			title: shownReviewStatusDef(
				REVIEW_STATUS_DEFS,
				review.status,
				null,
				review.feedbackAfterReview,
			).label,
			detail: (
				<>
					{elapsed !== undefined && <span className="block">{elapsed} after it was asked for</span>}
					{review.stopReason !== null && (
						<span className="block">{reviewStopReasonSentence(review.stopReason)}</span>
					)}
				</>
			),
		});
	}
	const delivered = firstDeliveryAfter(review.completedAt, trace);
	if (delivered !== undefined) {
		events.push({
			key: "delivered",
			utcDay,
			at: delivered,
			title: "First feedback on the work delivered",
			detail: wait(review.completedAt, delivered, (length) => `${length} after the review ended`),
		});
	}
	return events;
}

/** The first delivery that followed the review. Feedback that an earlier review wrote can be older. */
function firstDeliveryAfter(
	completedAt: Date | null,
	trace: ReviewTrace | undefined,
): Date | undefined {
	if (completedAt === null) {
		return undefined;
	}
	let first: Date | undefined;
	for (const { deliveredAt } of trace?.content?.feedback.onWork ?? []) {
		if (deliveredAt !== null && deliveredAt >= completedAt && (!first || deliveredAt < first)) {
			first = deliveredAt;
		}
	}
	return first;
}

/** What an operator needs to find a job in traces and logs, and how it ended. */
function ReviewJobs({ jobs, times }: { jobs: ReviewJob[] | undefined; times: boolean }) {
	return (
		<Section level={4} size="sm" title="Jobs" className="space-y-2">
			{jobs === undefined || jobs.length === 0 ? (
				<p className="text-sm text-muted-foreground">{JOBS_EXPIRED}</p>
			) : (
				<ol aria-label="Jobs" className="space-y-3 text-sm">
					{jobs.map((job) => (
						<ReviewJobEntry key={job.id} job={job} times={times} />
					))}
				</ol>
			)}
		</Section>
	);
}

// A hidden review's job times are UTC days, so a length between them would be false (ADR 0125 decision 14).
function ReviewJobEntry({ job, times }: { job: ReviewJob; times: boolean }) {
	// The server records NONE until the job ends, so on an active job it means "not yet", not "nothing".
	const active = job.status === "QUEUED" || job.status === "RUNNING";
	return (
		<li className="min-w-0 space-y-1">
			<p className="flex flex-wrap items-center gap-2">
				<span className="font-medium">{attemptLabel(job.attempt)}</span>
				<StatusBadge def={definitionFor(REVIEW_JOB_STATUS_DEFS, job.status)} />
				{(!active || job.processingStatus !== "NONE") && (
					<StatusBadge def={definitionFor(REVIEW_JOB_PROCESSING_DEFS, job.processingStatus)} />
				)}
				{times && job.startedAt !== null && job.completedAt !== null && (
					<span className="text-muted-foreground tabular-nums">
						Ran for {durationBetween(job.startedAt, job.completedAt)}
					</span>
				)}
			</p>
			{/* The job's traceId is a random submission reference, not the trace an attempt runs in.
			    An attempt's spans carry the job id as hephaestus.job.id, its log lines as job.id. */}
			<p className="text-muted-foreground">
				Job ID <code className="text-xs break-all">{job.id}</code>, as{" "}
				<code className="text-xs">hephaestus.job.id</code> in traces and{" "}
				<code className="text-xs">job.id</code> in logs
			</p>
			{hasText(job.errorMessage) && (
				<CodeBlock size="sm">
					<CodeBlockHeader>
						<CodeBlockTitle>Job error</CodeBlockTitle>
						<CodeBlockActions>
							<CopyButton
								value={job.errorMessage}
								aria-label={`Copy error for ${attemptLabel(job.attempt)}`}
							/>
						</CodeBlockActions>
					</CodeBlockHeader>
					<CodeBlockContent wrap className="max-h-48">
						{job.errorMessage}
					</CodeBlockContent>
				</CodeBlock>
			)}
		</li>
	);
}

function technicalFacts(workspaceSlug: string, review: ReviewDetail): TechnicalFact[] {
	const { cost, usage } = review;
	const attempts = usage?.attempts ?? [];
	// A personal review names no attempts, so a running one without a cost has none recorded yet.
	const nothingRecorded =
		usage === null ? cost.priced && Number(cost.costUsd) === 0 : attempts.length === 0;
	const usagePending = isActiveReview(review.status) && nothingRecorded;
	const facts: TechnicalFact[] = [
		{ label: "Review ID", value: <code>{review.id}</code>, copy: review.id },
		...(hasText(review.itemVersion)
			? [
					{
						label: "Reviewed version",
						value: <code>{review.itemVersion}</code>,
						copy: review.itemVersion,
					},
				]
			: []),
		{
			label: "Cost",
			value: (
				<>
					<span className="block">{usagePending ? "Not recorded yet" : costText(cost, usage)}</span>
					{attempts.length > 1 && (
						<ol className="text-muted-foreground tabular-nums">
							{attempts.map((attempt) => (
								<li key={`${attempt.jobId}-${attempt.attempt}`}>
									<span className="block">
										{attemptLabel(attempt.attempt)}: {attemptCostText(attempt)}
									</span>
									<span className="block">{attemptUsageText(attempt)}</span>
								</li>
							))}
						</ol>
					)}
					<InlineLink
						render={<Link to="/w/$workspaceSlug/admin/usage" params={{ workspaceSlug }} />}
					>
						Usage and budget
					</InlineLink>
				</>
			),
		},
		{ label: "Model", value: hasText(review.model) ? review.model : "—" },
		...(usage === null ? [] : callFacts(usage, usagePending)),
	];
	if (review.batchId !== null) {
		facts.push({ label: "Batch ID", value: <code>{review.batchId}</code>, copy: review.batchId });
	}
	return facts;
}

function callFacts(usage: ReviewUsage, pending: boolean): TechnicalFact[] {
	const { attempts, calls, inputTokens, outputTokens } = usage;
	const cache = reviewCacheUsage(attempts);
	let reasoning = 0;
	for (const attempt of attempts) {
		reasoning += attempt.reasoningTokens;
	}
	const writtenTokens =
		reasoning > 0
			? `${formatOptionalNumber(outputTokens)} (${formatOptionalNumber(reasoning)} of it reasoning)`
			: formatOptionalNumber(outputTokens);
	return [
		{ label: "Review model calls", value: formatOptionalNumber(calls) },
		{ label: "Tokens read", value: formatOptionalNumber(inputTokens) },
		{ label: "Tokens written", value: writtenTokens },
		{
			label: "Cache tokens",
			value: `${formatOptionalNumber(cache.read)} read · ${formatOptionalNumber(cache.written)} written`,
		},
		{ label: "Input from cache", value: inputFromCacheText(cache) },
	].map((fact) => (pending ? { ...fact, value: "Not recorded yet" } : fact));
}

function GeneratedPaths({ review }: { review: ReviewDetail }) {
	const { generatedPaths } = review;
	if (generatedPaths === null) {
		return null;
	}
	return (
		<Section
			level={4}
			size="sm"
			title="Generated paths"
			description="Kept as generated output, not judged as hand-written work."
			className="space-y-2 text-sm"
		>
			{generatedPaths.withheld ? (
				<p className="text-muted-foreground">
					{hasText(generatedPaths.reason)
						? generatedPaths.reason
						: "Generated paths were not checked for this review."}
				</p>
			) : (
				<>
					<p className="break-all">
						Patterns:{" "}
						{generatedPaths.patterns.length > 0
							? generatedPaths.patterns.join(", ")
							: "None configured"}
					</p>
					{generatedPaths.excludedPaths.length > 0 ? (
						<ul className="list-inside list-disc">
							{generatedPaths.excludedPaths.map((excluded) => (
								<li key={excluded}>
									<code className="break-all">{excluded}</code>
								</li>
							))}
						</ul>
					) : (
						<p className="text-muted-foreground">No changed paths matched.</p>
					)}
				</>
			)}
		</Section>
	);
}

// The tree's code loads with the first review sheet, not with every Practice reviews tab.
const fileCoverageTree = lazyComponent<FileCoverageTreeProps>(async () => {
	const tree = await import("@/areas/reviews/review-coverage/FileCoverageTree");
	return tree.FileCoverageTree;
});

/** Loads the files tree ahead of its first use, so it then renders in the same pass. */
export const loadFileCoverageTree = fileCoverageTree.preload;

/** Folds while it has files to show; a saved fold never hides a failed read or its retry. */
function ReviewFiles({ state }: { state: FileCoverageState }) {
	const FileCoverageTree = useLazyComponent(fileCoverageTree);
	const workspaceSlug = use(ReviewPageWorkspace);
	const router = useRouter();
	return (
		<Section
			level={3}
			size="lg"
			title="Files"
			description="Practice outcomes by file."
			foldKey={state.status === "error" ? undefined : levelFoldKey("review", "files")}
			className="min-w-0"
		>
			<Suspense fallback={<LevelBodySkeleton />}>
				{workspaceSlug === undefined ? (
					<DetailStackAnchors>
						{(href) => (
							<FileCoverageTree
								state={state}
								observationHref={(resultId) => href(resultLevel(resultId))}
							/>
						)}
					</DetailStackAnchors>
				) : (
					<FileCoverageTree
						state={state}
						observationHref={(resultId) =>
							router.buildLocation({
								to: "/w/$workspaceSlug/admin/practices/reviews/results",
								params: { workspaceSlug },
								search: detailSearch(resultLevel(resultId)),
							}).publicHref
						}
					/>
				)}
			</Suspense>
		</Section>
	);
}

function ReviewFeedbackChecks({ state }: { state: PanelState<{ checks: FeedbackCheck[] }> }) {
	if (state.status === "ready" && state.checks.length === 0) {
		return null;
	}
	return (
		<Section
			level={3}
			size="lg"
			title="Feedback checks of the review"
			foldKey={state.status === "error" ? undefined : levelFoldKey("review", "feedback-checks")}
			className="min-w-0"
		>
			{state.status === "loading" && <LevelBodySkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the feedback checks"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <FeedbackChecks checks={state.checks} />}
		</Section>
	);
}
