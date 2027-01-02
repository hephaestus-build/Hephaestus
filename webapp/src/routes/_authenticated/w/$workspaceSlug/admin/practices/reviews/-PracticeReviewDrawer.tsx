import { useQuery } from "@tanstack/react-query";
import {
	getPracticeDefinitionOptionsOptions,
	listPracticeGroupsOptions,
	listPracticesOptions,
	listPracticeVersionsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ItemTrace, ReviewRequestOutcome, WorkAction } from "@/api/types.gen";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { TrialResultContainer } from "@/areas/evaluation/runs/TrialResultContainer";
import { ReviewCalls } from "@/areas/evaluation/traces/ReviewCalls";
import { TraceLevelContainer } from "@/areas/evaluation/traces/TraceLevelContainer";
import { useReviewCalls } from "@/areas/evaluation/traces/use-review-calls";
import { useRecordLineage } from "@/areas/evaluation/traces/use-review-lineage";
import { useItemTrace } from "@/areas/evaluation/traces/use-traced-item";
import { WorkspacePracticeDefinitionPreview } from "@/areas/learning/catalog/adoption/admin/WorkspacePracticeDefinitionPreview";
import { usePracticeBySlug } from "@/areas/learning/catalog/use-practice-choices";
import { eventLabel } from "@/areas/learning/material/admin/review-events";
import { useCheckController } from "@/areas/reviews/hooks/use-check-controller";
import {
	type AcceptedReviewRequest,
	useRequestPracticeReview,
} from "@/areas/reviews/hooks/use-request-practice-review";
import { CheckFeedbackList } from "@/areas/reviews/runs/admin/CheckFeedbackList";
import { CheckLevel } from "@/areas/reviews/runs/admin/CheckLevel";
import { FeedbackCountLinks } from "@/areas/reviews/runs/admin/FeedbackCountLinks";
import { FeedbackLevelContainer } from "@/areas/reviews/runs/admin/FeedbackLevelContainer";
import { levelFoldKey } from "@/areas/reviews/runs/admin/level-folds";
import { PracticeFeedback } from "@/areas/reviews/runs/admin/PracticeFeedback";
import { PracticeLevel, type PracticeLevelProps } from "@/areas/reviews/runs/admin/PracticeLevel";
import { ProblemLevel } from "@/areas/reviews/runs/admin/ProblemLevel";
import { REQUEST_BLOCKED } from "@/areas/reviews/runs/admin/RequestReviewAction";
import { levelRecord } from "@/areas/reviews/runs/admin/review-layers";
import {
	PRACTICE_REVIEW_LEVEL_LABELS,
	type PracticeReviewLevel,
} from "@/areas/reviews/runs/admin/review-levels";
import { ReviewLevel } from "@/areas/reviews/runs/admin/ReviewLevel";
import { ReviewPageWorkspace } from "@/areas/reviews/runs/admin/ReviewRecordLink";
import { WorkLevel } from "@/areas/reviews/runs/admin/WorkLevel";
import { RefusalFixLink } from "@/areas/reviews/runs/RefusalFixLink";
import { ReviewRefusalAlert } from "@/areas/reviews/runs/ReviewRefusalAlert";
import { ReviewRequestedNotice } from "@/areas/reviews/runs/ReviewRequestedNotice";
import { useLatestPracticeCheck } from "@/areas/reviews/runs/use-check-list";
import { useReviewProblem } from "@/areas/reviews/runs/use-check-record";
import { useReviewWhileActive } from "@/areas/reviews/runs/use-current-review";
import { useItemFacts } from "@/areas/reviews/runs/use-item-facts";
import { useStaffRunStep } from "@/areas/reviews/runs/use-run-step";
import { useWorkHasActiveReview, useWorkReviews } from "@/areas/reviews/runs/use-work-reviews";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { AlertRegion } from "@/components/ui/alert";
import { currentDefinition } from "@/domain/learning/practice-definition";
import { type RecordRef, REVIEWABLE_ON_DEMAND } from "@/domain/reviews/review-runs";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { combineReadFailures, panelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";
import { useReviewController } from "./-use-review-controller";

export interface PracticeReviewDrawerProps {
	workspaceSlug: string;
	/** The open levels: a record's sheet, a trace, or a trace with one record's sheet over it. */
	stack: PracticeReviewLevel[];
	onClose: (depth: number) => void;
	/** Opens a record's sheet over the trace, the one level a trace has above it. */
	onOpenOverTrace: (record: RecordRef) => void;
	/** The heading of the page, which takes focus when no control of the page can (`DetailDrawerStack`). */
	removedFocusId: string;
}

const labelOf = (entry: PracticeReviewLevel) => PRACTICE_REVIEW_LEVEL_LABELS[entry.kind];

/**
 * What Practice reviews opens over its tabs (`review-layers.ts`): one record's sheet from a row, a
 * record's trace from a row's Trace, and from a step of the trace that step's record's sheet over
 * it. Each level reads its own record. Every level is the stack's one width, as on the Practice
 * profile, so a sheet over the trace leaves the same column of it in view as any level over another.
 */
export function PracticeReviewDrawer({
	workspaceSlug,
	stack,
	onClose,
	onOpenOverTrace,
	removedFocusId,
}: PracticeReviewDrawerProps) {
	const pathAt = levelPathAt(stack, { pageLabel: "Reviews", labelOf });
	return (
		<DetailDrawerStack stack={stack} onClose={onClose} removedFocusId={removedFocusId}>
			{(entry, level) => {
				const record = levelRecord(entry);
				if (record === undefined) {
					return null;
				}
				const shared = { workspaceSlug, nested: level.nested, path: pathAt(level) };
				if (entry.kind === "trace") {
					return <TraceLevelRead {...shared} record={record} onOpen={onOpenOverTrace} />;
				}
				switch (record.kind) {
					case "review": {
						return <ReviewLevelRead {...shared} reviewId={record.id} />;
					}
					case "check": {
						return <CheckLevelRead {...shared} checkId={record.id} />;
					}
					case "problem": {
						return <ProblemLevelRead {...shared} problemId={record.id} />;
					}
					case "feedback": {
						return <FeedbackLevelContainer {...shared} feedbackId={record.id} />;
					}
					case "item": {
						return <WorkReviewRead {...shared} itemId={record.id} />;
					}
					case "practice": {
						return <PracticeLevelRead {...shared} practiceSlug={record.id} />;
					}
				}
			}}
		</DetailDrawerStack>
	);
}

interface LevelReadProps {
	workspaceSlug: string;
	nested: boolean;
	path: LevelPath;
}

/**
 * The answer to the last ask: why it started nothing, or the way to the review it created. That
 * review opens in the asking level's place only when the reader follows the link, so Back returns
 * to the record they asked from, still as it was.
 */
export function RequestOutcome({
	workspaceSlug,
	refusal,
	accepted,
}: {
	workspaceSlug: string;
	refusal: ReviewRequestOutcome | undefined;
	/** Each level is keyed by its record and asks with its own hook, so its answer is about its work. */
	accepted: AcceptedReviewRequest | undefined;
}) {
	return (
		<>
			<AlertRegion>
				{refusal !== undefined && (
					<ReviewRefusalAlert
						refusal={refusal}
						fix={
							refusal.reason !== undefined && (
								<RefusalFixLink workspaceSlug={workspaceSlug} reason={refusal.reason} />
							)
						}
					/>
				)}
			</AlertRegion>
			{refusal === undefined && accepted !== undefined && (
				<ReviewRequestedNotice
					review={
						<ReviewLink
							workspaceSlug={workspaceSlug}
							reviewId={accepted.reviewId}
							view="workspace"
						/>
					}
				/>
			)}
		</>
	);
}

function useEventLabel(workspaceSlug: string): (name: string) => string {
	const options = useQuery(getPracticeDefinitionOptionsOptions({ path: { workspaceSlug } })).data;
	const events = options?.itemTypes.flatMap((type) => type.events) ?? [];
	return (name) => eventLabel(name, events);
}

// ------------------------------------------------------------------------------------------------
// The record sheets
// ------------------------------------------------------------------------------------------------

function TraceLevelRead(
	props: LevelReadProps & { record: RecordRef; onOpen: (record: RecordRef) => void },
) {
	const labelEvent = useEventLabel(props.workspaceSlug);
	const { workspaceSlug, record } = props;
	const slug = record.kind === "practice" ? record.id : undefined;
	const version = usePracticeBySlug(workspaceSlug, slug).data?.currentVersion;
	const { newest, loadingCheck } = useLatestPracticeCheck(workspaceSlug, slug);
	const trace = useRecordLineage(workspaceSlug, record, newest?.id);
	const reviewQuery = useReviewWhileActive(workspaceSlug, trace.reviewId);
	const { administrationWorkspace, administrationWorkspaceSlug, workspaces } = useWorkspaceAccess();
	const practicesEnabled =
		administrationWorkspaceSlug === workspaceSlug
			? administrationWorkspace?.practicesEnabled
			: workspaces.find((workspace) => workspace.workspaceSlug === workspaceSlug)?.practicesEnabled;

	return (
		<TraceLevelContainer
			trace={trace}
			newest={newest}
			loadingCheck={loadingCheck}
			reviewQuery={reviewQuery}
			practiceName={version?.definition?.name ?? version?.name ?? undefined}
			practicesEnabled={practicesEnabled}
			{...props}
			labelEvent={labelEvent}
		/>
	);
}

export function ReviewLevelRead({
	workspaceSlug,
	reviewId,
	...props
}: {
	workspaceSlug: string;
	reviewId: string;
	nested?: boolean;
	path?: LevelPath;
}) {
	const controller = useReviewController(workspaceSlug, reviewId);
	const labelEvent = useEventLabel(workspaceSlug);
	// The sheet shows the work, so a refusal is said on it.
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const review = controller.review.status === "ready" ? controller.review.review : undefined;
	const { detail, ...calls } = useReviewCalls(
		{ workspaceSlug, reviewId },
		review,
		controller.calls,
	);
	const step = useStaffRunStep(workspaceSlug, detail.link, 15_000);
	const item = review?.item;
	const requestable = item !== undefined && REVIEWABLE_ON_DEMAND.has(item.kind);
	const otherActive = useWorkHasActiveReview(workspaceSlug, requestable ? item.id : undefined);
	return (
		<ReviewPageWorkspace value={props.path === undefined ? workspaceSlug : undefined}>
			<ReviewLevel
				testResult={
					review?.id === reviewId && (
						<TrialResultContainer workspaceSlug={workspaceSlug} review={review} />
					)
				}

				{...props}
				{...controller}
				calls={
					review !== undefined && (
						<ReviewCalls
							{...calls}
							detail={detail.withStep(step)}
							foldKey={levelFoldKey("review", "calls")}
						/>
					)
				}
				renderPracticeFeedback={(check) => <PracticeFeedback {...check} />}
				renderFeedbackCounts={(shown) => (
					<FeedbackCountLinks workspaceSlug={workspaceSlug} review={shown} />
				)}
				workspaceSlug={workspaceSlug}
				eventLabel={labelEvent}
				onRequestReview={requestable ? () => request.ask(item.id) : undefined}
				requestingReview={request.asking !== undefined}
				requestBlocked={otherActive ? REQUEST_BLOCKED.active : undefined}
				requestOutcome={
					<RequestOutcome
						workspaceSlug={workspaceSlug}
						refusal={request.refusal?.outcome}
						accepted={request.accepted}
					/>
				}
			/>
		</ReviewPageWorkspace>
	);
}

function CheckLevelRead({
	checkId,
	workspaceSlug,
	...props
}: LevelReadProps & { checkId: string }) {
	const controller = useCheckController(workspaceSlug, checkId);
	return (
		<CheckLevel
			workspaceSlug={workspaceSlug}
			{...props}
			{...controller}
			renderFeedback={(feedback) => <CheckFeedbackList feedback={feedback} />}
		/>
	);
}

function ProblemLevelRead({
	problemId,
	workspaceSlug,
	...props
}: LevelReadProps & { problemId: string }) {
	const read = useReviewProblem(workspaceSlug, problemId);
	return (
		<ProblemLevel
			{...props}
			problem={read.status === "ready" ? { status: "ready", problem: read.data } : read}
		/>
	);
}

export function WorkReviewRead({
	workspaceSlug,
	itemId,
	requestReview,
	...props
}: Partial<Pick<LevelReadProps, "path" | "nested">> & {
	workspaceSlug: string;
	itemId: string;
	/** What the answer of the item says about a review request. Absent if not known: then nothing offers one. */
	requestReview?: WorkAction;
}) {
	const labelEvent = useEventLabel(workspaceSlug);
	const traceQuery = useItemTrace(workspaceSlug, itemId, reviewing);
	const factsQuery = useItemFacts(workspaceSlug, itemId);
	const running = reviewing(traceQuery.data);
	const reviewsQuery = useWorkReviews(workspaceSlug, itemId, running);
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const refusal =
		requestReview?.allowed === false ? firstNonBlank(requestReview.reason) : undefined;
	const traced = panelState(traceQuery, (trace) => ({
		status: "ready" as const,
		item: trace.item,
	}));
	// The item routes answer 404 for a board (ADR 0167 decision 3). Its
	// reviews still name it, so the sheet lists them without the events and facts it cannot read.
	const untraced = problemStatusOf(traceQuery.error) === 404;
	return (
		<WorkLevel
			{...props}
			workspaceSlug={workspaceSlug}
			item={
				untraced
					? panelState(reviewsQuery, ({ content: [newest] }) =>
							newest === undefined ? traced : { status: "ready" as const, item: newest.item },
						)
					: traced
			}
			events={
				untraced
					? undefined
					: panelState(traceQuery, (trace) => ({
							status: "ready" as const,
							events: trace.events,
						}))
			}
			eventLabel={labelEvent}
			reviews={traceQuery.data?.reviews}
			reviewList={panelState(reviewsQuery, ({ content, totalElements }) => ({
				status: "ready" as const,
				reviews: content,
				total: totalElements,
			}))}
			facts={
				untraced
					? undefined
					: panelState(factsQuery, ({ facts }) => ({ status: "ready" as const, facts }))
			}
			onRequestReview={
				requestReview !== undefined && (requestReview.allowed || refusal !== undefined)
					? () => request.ask(itemId)
					: undefined
			}
			requesting={request.asking !== undefined}
			// A review that started after the item was read is in the trace, not in the answer of the item.
			requestBlocked={refusal ?? (running ? REQUEST_BLOCKED.active : undefined)}
			requestOutcome={
				<RequestOutcome
					workspaceSlug={workspaceSlug}
					refusal={request.refusal?.outcome}
					accepted={request.accepted}
				/>
			}
		/>
	);
}

function PracticeLevelRead({
	workspaceSlug,
	practiceSlug,
	...props
}: LevelReadProps & { practiceSlug: string }) {
	const practicesQuery = useQuery(listPracticesOptions({ path: { workspaceSlug } }));
	const optionsQuery = useQuery(getPracticeDefinitionOptionsOptions({ path: { workspaceSlug } }));
	const groupsQuery = useQuery(listPracticeGroupsOptions({ path: { workspaceSlug } }));
	const versionsQuery = useQuery(
		listPracticeVersionsOptions({ path: { workspaceSlug, practiceSlug } }),
	);
	const practice = practicesQuery.data?.find((candidate) => candidate.slug === practiceSlug);
	const failure = combineReadFailures([practicesQuery, optionsQuery]);
	let state: PracticeLevelProps["practice"];
	if (failure !== undefined) {
		state = failure;
	} else if (practicesQuery.data === undefined || optionsQuery.data === undefined) {
		state = { status: "loading" };
	} else if (practice === undefined) {
		state = { status: "missing" };
	} else {
		state = {
			status: "ready",
			practice,
			definition: (
				<WorkspacePracticeDefinitionPreview
					slug={practice.slug}
					kind={practice.kind}
					definition={currentDefinition(practice)}
					version={practice.currentVersion.number}
					options={optionsQuery.data}
					headingLevel={4}
				/>
			),
			groupName: groupsQuery.data?.find((group) => group.slug === practice.groupSlug)?.name,
		};
	}
	return (
		<PracticeLevel
			{...props}
			workspaceSlug={workspaceSlug}
			practice={state}
			versions={panelState(versionsQuery, (versions) => ({
				status: "ready" as const,
				versions,
			}))}
		/>
	);
}

function reviewing(trace: ItemTrace | undefined): boolean {
	return trace?.reviews.some((review) => isActiveReview(review.status)) === true;
}
