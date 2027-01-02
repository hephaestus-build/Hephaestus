import { skipToken, useQuery } from "@tanstack/react-query";
import {
	getItemFactsOptions,
	getItemEvaluationTraceOptions,
	getPracticeDefinitionOptionsOptions,
	getPracticeTrialOptions,
	getReviewProblemOptions,
	listPracticeGroupsOptions,
	listPracticesOptions,
	listPracticeVersionsOptions,
	listReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ItemTrace, ReviewRequestOutcome, WorkAction } from "@/api/types.gen";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { ReviewCalls } from "@/areas/evaluation/traces/ReviewCalls";
import { TraceLevelContainer } from "@/areas/evaluation/traces/TraceLevelContainer";
import { useReviewCallDetail } from "@/areas/evaluation/traces/use-review-call-detail";
import { WorkspacePracticeDefinitionPreview } from "@/areas/learning/catalog/adoption/admin/WorkspacePracticeDefinitionPreview";
import { eventLabel } from "@/areas/learning/material/admin/review-events";
import { useCheckController } from "@/areas/reviews/hooks/use-check-controller";
import { useFeedbackController } from "@/areas/reviews/hooks/use-feedback-controller";
import {
	type AcceptedReviewRequest,
	useRequestPracticeReview,
} from "@/areas/reviews/hooks/use-request-practice-review";
import { CheckLevel } from "@/areas/reviews/runs/admin/CheckLevel";
import { FeedbackLevel } from "@/areas/reviews/runs/admin/FeedbackLevel";
import { levelFoldKey } from "@/areas/reviews/runs/admin/level-folds";
import { PracticeLevel, type PracticeLevelProps } from "@/areas/reviews/runs/admin/PracticeLevel";
import { ProblemLevel } from "@/areas/reviews/runs/admin/ProblemLevel";
import { REQUEST_BLOCKED } from "@/areas/reviews/runs/admin/RequestReviewAction";
import { levelRecord } from "@/areas/reviews/runs/admin/review-layers";
import {
	PRACTICE_REVIEW_LEVEL_LABELS,
	type PracticeReviewLevel,
} from "@/areas/reviews/runs/admin/review-levels";
import { ReviewLevel } from "@/areas/reviews/runs/admin/ReviewLevel";
import { WorkLevel } from "@/areas/reviews/runs/admin/WorkLevel";
import { RefusalFixLink } from "@/areas/reviews/runs/RefusalFixLink";
import { ReviewRefusalAlert } from "@/areas/reviews/runs/ReviewRefusalAlert";
import { ReviewRequestedNotice } from "@/areas/reviews/runs/ReviewRequestedNotice";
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
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useReviewController } from "./-use-review-controller";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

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
						return <FeedbackLevelRead {...shared} feedbackId={record.id} />;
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
	const { workspaceSlug } = props;
	const { administrationWorkspace, administrationWorkspaceSlug, workspaces } = useWorkspaceAccess();
	const practicesEnabled =
		administrationWorkspaceSlug === workspaceSlug
			? administrationWorkspace?.practicesEnabled
			: workspaces.find((workspace) => workspace.workspaceSlug === workspaceSlug)?.practicesEnabled;

	return (
		<TraceLevelContainer practicesEnabled={practicesEnabled} {...props} labelEvent={labelEvent} />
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
	const callDetail = useReviewCallDetail(
		{ workspaceSlug, reviewId },
		review?.contentState === "SHOWN" &&
			review.audience !== "PERSONAL" &&
			controller.calls.status === "ready" &&
			controller.calls.journal.contentState === "SHOWN"
			? controller.calls.journal.calls
			: undefined,
	);
	const item = review?.item;
	const readTrial =
		review?.id === reviewId &&
		review.origin === "TRIAL" &&
		review.contentState === "SHOWN" &&
		!isActiveReview(review.status);
	const trial = useEvidenceRead({
		...getPracticeTrialOptions({ path: { workspaceSlug, trialId: reviewId } }),
		enabled: readTrial,
	});
	const checked =
		readTrial && trial.status === "ready" && trial.data.id === reviewId ? trial.data : undefined;
	const requestable = item !== undefined && REVIEWABLE_ON_DEMAND.has(item.kind);
	const activeOptions = listReviewsOptions({
		path: { workspaceSlug },
		query: { itemId: item?.id, status: ["QUEUED", "RUNNING"], size: 1 },
	});
	const activeQuery = useQuery({
		...activeOptions,
		queryFn: requestable ? activeOptions.queryFn : skipToken,
		// Another review of the work ends with no signal to this sheet, so ask again while one is active.
		refetchInterval: ({ state }) =>
			(state.data?.content.length ?? 0) > 0 ? ACTIVE_POLL_MS : false,
	});
	const otherActive = (activeQuery.data?.content.length ?? 0) > 0;
	return (
		<ReviewLevel
			trial={checked}

			{...props}
			{...controller}
			calls={
				review !== undefined && (
					<ReviewCalls
						state={controller.calls}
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
			}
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
	);
}

function CheckLevelRead({
	checkId,
	workspaceSlug,
	...props
}: LevelReadProps & { checkId: string }) {
	const controller = useCheckController(workspaceSlug, checkId);
	return <CheckLevel workspaceSlug={workspaceSlug} {...props} {...controller} />;
}

function ProblemLevelRead({
	problemId,
	workspaceSlug,
	...props
}: LevelReadProps & { problemId: string }) {
	const read = useEvidenceRead(getReviewProblemOptions({ path: { workspaceSlug, problemId } }));
	return (
		<ProblemLevel
			{...props}
			problem={read.status === "ready" ? { status: "ready", problem: read.data } : read}
		/>
	);
}

function FeedbackLevelRead({
	feedbackId,
	workspaceSlug,
	...props
}: LevelReadProps & { feedbackId: string }) {
	const controller = useFeedbackController(workspaceSlug, feedbackId);
	return <FeedbackLevel {...props} {...controller} />;
}

/** How many reviews the sheet of a piece of work lists; the Reviews tab has all of them. */
const WORK_REVIEWS = 20;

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
	const traceQuery = useQuery({
		...getItemEvaluationTraceOptions({ path: { workspaceSlug, itemId } }),
		retry: false,
		refetchInterval: (check) => (reviewing(check.state.data) ? ACTIVE_POLL_MS : false),
	});
	const factsQuery = useQuery({
		...getItemFactsOptions({ path: { workspaceSlug, itemId } }),
		// An item outside the monitored repositories has no facts: asking again answers the same.
		retry: false,
	});
	const running = reviewing(traceQuery.data);
	const reviewsQuery = useQuery({
		...listReviewsOptions({ path: { workspaceSlug }, query: { itemId, size: WORK_REVIEWS } }),
		// The two reads poll on their own, so the end of a review can reach the trace first.
		refetchInterval: (check) =>
			running || check.state.data?.content.some(({ status }) => isActiveReview(status)) === true
				? ACTIVE_POLL_MS
				: false,
	});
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
