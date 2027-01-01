import { hashKey, skipToken, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { WorkspacePracticeDefinitionPreview } from "@/areas/practices/admin/practices/WorkspacePracticeDefinitionPreview";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { ItemReference } from "@/integrations/items/ItemReference";
import { currentDefinition } from "@/lib/practice-definition";

import {
	getItemFactsOptions,
	getItemTraceOptions,
	getPracticeDefinitionOptionsOptions,
	getPracticeTrialOptions,
	getReviewLineageOptions,
	getReviewOptions,
	getReviewProblemOptions,
	listPracticeGroupsOptions,
	listPracticesOptions,
	listPracticeVersionsOptions,
	listReviewChecksOptions,
	listReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	ItemEvent,
	ItemTrace,
	Practice,
	ReviewLineage,
	ReviewRequestOutcome,
	WorkAction,
} from "@/api/types.gen";
import { eventLabel } from "@/areas/practices/admin/practice-editor/review-events";
import { CheckLevel } from "@/areas/reviews/admin/practice-reviews/CheckLevel";
import { FeedbackLevel } from "@/areas/reviews/admin/practice-reviews/FeedbackLevel";
import {
	PracticeLevel,
	type PracticeLevelProps,
} from "@/areas/reviews/admin/practice-reviews/PracticeLevel";
import { ProblemLevel } from "@/areas/reviews/admin/practice-reviews/ProblemLevel";
import { REQUEST_BLOCKED } from "@/areas/reviews/admin/practice-reviews/RequestReviewAction";
import {
	levelRecord,
	type RecordRef,
	rowActionsId,
} from "@/areas/reviews/admin/practice-reviews/review-layers";
import {
	PRACTICE_REVIEW_LEVEL_LABELS,
	type PracticeReviewLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/review-runs";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import type { TraceNode } from "@/areas/reviews/admin/practice-reviews/review-trace";
import { ReviewLevel } from "@/areas/reviews/admin/practice-reviews/ReviewLevel";
import { useTraceDisplay } from "@/areas/reviews/admin/practice-reviews/trace-display";
import { ALL_STEPS, type TraceFilter } from "@/areas/reviews/admin/practice-reviews/trace-filter";
import {
	type TraceChainState,
	TraceLevel,
} from "@/areas/reviews/admin/practice-reviews/TraceLevel";
import { WorkLevel } from "@/areas/reviews/admin/practice-reviews/WorkLevel";
import { useCheckController } from "@/areas/reviews/hooks/use-check-controller";
import { useFeedbackController } from "@/areas/reviews/hooks/use-feedback-controller";
import {
	type AcceptedReviewRequest,
	useRequestPracticeReview,
} from "@/areas/reviews/hooks/use-request-practice-review";
import { useReviewCallDetail } from "@/areas/reviews/hooks/use-review-call-detail";
import { useReviewController } from "@/areas/reviews/hooks/use-review-controller";
import {
	type ReviewLineageTarget,
	useReviewLineage,
} from "@/areas/reviews/hooks/use-review-lineage";
import { RefusalFixLink } from "@/areas/reviews/practice-trace/RefusalFixLink";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { AlertRegion } from "@/components/ui/alert";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { combineReadFailures, keepsLastRead, panelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export interface PracticeReviewDrawerProps {
	workspaceSlug: string;
	/** The open levels: a record's sheet, a trace, or a trace with one record's sheet over it. */
	stack: PracticeReviewLevel[];
	onClose: (depth: number) => void;
	/** Opens a record's sheet over the trace, the one level a trace has above it. */
	onOpenOverTrace: (record: RecordRef) => void;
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
}: PracticeReviewDrawerProps) {
	const pathAt = levelPathAt(stack, { pageLabel: "Reviews", labelOf });
	const [first] = stack;
	const opened = first === undefined ? undefined : levelRecord(first);
	return (
		<DetailDrawerStack
			stack={stack}
			onClose={onClose}
			removedFocusId={opened === undefined ? undefined : rowActionsId(opened)}
		>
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
					<TraceRefusalAlert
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

function practiceName(practice: Practice): string | undefined {
	return practice.currentVersion.definition?.name ?? practice.currentVersion.name ?? undefined;
}

// ------------------------------------------------------------------------------------------------
// The trace
// ------------------------------------------------------------------------------------------------

/** The check that records a problem, from the edge the lineage draws to it. */
function recordingResult(
	lineage: ReviewLineage | undefined,
	problemId: string,
): string | undefined {
	const from = lineage?.edges.find(
		(edge) => edge.relation === "RECORDS" && edge.to === `problem:${problemId}`,
	)?.from;
	return from?.startsWith("check:") === true ? from.slice("check:".length) : undefined;
}

function hereOf(
	record: RecordRef,
	newestResult: string | undefined,
	lineage: ReviewLineage | undefined,
): TraceNode | undefined {
	switch (record.kind) {
		case "review": {
			return { kind: "review" };
		}
		case "item": {
			return { kind: "work" };
		}
		case "check":
		case "feedback": {
			return { kind: record.kind, id: record.id };
		}
		case "problem": {
			// A trace has no step per problem, so it stands on the check that records it.
			const check = recordingResult(lineage, record.id);
			return check === undefined ? undefined : { kind: "check", id: check };
		}
		case "practice": {
			return newestResult === undefined ? undefined : { kind: "check", id: newestResult };
		}
	}
}

function lineageTarget(
	record: RecordRef,
	newestResult: string | undefined,
): ReviewLineageTarget | undefined {
	switch (record.kind) {
		case "review": {
			return { kind: "REVIEW", reviewId: record.id };
		}
		case "check": {
			return { kind: "CHECK", checkId: record.id };
		}
		case "problem": {
			return { kind: "PROBLEM", problemId: record.id };
		}
		case "feedback": {
			return { kind: "FEEDBACK", feedbackId: record.id };
		}
		case "item": {
			return { kind: "ITEM", itemId: record.id };
		}
		case "practice": {
			return newestResult === undefined ? undefined : { kind: "CHECK", checkId: newestResult };
		}
	}
}

function traceDescription(record: RecordRef): string | undefined {
	switch (record.kind) {
		case "practice": {
			return "The trace of its newest check, narrowed to the practice.";
		}
		case "problem": {
			return "The trace of the check that records this problem. Feedback shows under that check; open a feedback to see which problem it rests on.";
		}
		case "review":
		case "check":
		case "feedback":
		case "item": {
			return undefined;
		}
	}
}

/** What the trace's head calls what it stands on. */
function traceTitle(
	record: RecordRef,
	lineage: ReviewLineage | undefined,
	practice: string | undefined,
) {
	const item = lineage?.nodes.find((node) => node.kind === "ITEM")?.item ?? undefined;
	const work = item ? (
		<ItemReference to={item.reference} level="short" interactive={false} />
	) : (
		"the work"
	);
	switch (record.kind) {
		case "review": {
			return <>Review of {work}</>;
		}
		case "check": {
			const check = lineage?.nodes.find((node) => node.check?.id === record.id)?.check;
			return check === undefined || check === null
				? PRACTICE_REVIEW_LEVEL_LABELS.check
				: (check.summary ?? check.practiceName);
		}
		case "problem": {
			const problem = lineage?.nodes.find((node) => node.problem?.id === record.id)?.problem;
			return problem?.summary ?? PRACTICE_REVIEW_LEVEL_LABELS.problem;
		}
		case "feedback": {
			return <>Feedback on {work}</>;
		}
		case "item": {
			return item ? (
				<ItemReference to={item.reference} level="named" interactive={false} />
			) : (
				PRACTICE_REVIEW_LEVEL_LABELS.item
			);
		}
		case "practice": {
			return practice ?? PRACTICE_REVIEW_LEVEL_LABELS.practice;
		}
	}
}

function latestEvent(trace: ItemTrace): ItemEvent | undefined {
	let latest: ItemEvent | undefined;
	for (const event of trace.events) {
		if (latest === undefined || event.occurredAt > latest.occurredAt) {
			latest = event;
		}
	}
	return latest;
}

// Items with no review have no lineage graph; use their latest recorded event instead.
function useRecordedItem(workspaceSlug: string, record: RecordRef) {
	const itemId = record.kind === "item" ? record.id : undefined;
	const traceOptions = getItemTraceOptions({ path: { workspaceSlug, itemId: itemId ?? "" } });
	const traced = useQuery({
		...traceOptions,
		queryFn: itemId === undefined ? skipToken : traceOptions.queryFn,
	});
	const withoutReview = traced.isSuccess && traced.data.reviews.length === 0;
	const askChain = itemId === undefined || !(traced.isPending || withoutReview);
	return { itemId, traced, askChain };
}

function useTraceReview(
	workspaceSlug: string,
	target: ReviewLineageTarget | undefined,
	reviewId: string | undefined,
) {
	const reviewOptions = getReviewOptions({ path: { workspaceSlug, reviewId: reviewId ?? "" } });
	const reviewQuery = useQuery({
		...reviewOptions,
		queryFn: reviewId === undefined ? skipToken : reviewOptions.queryFn,
		refetchInterval: ({ state }) =>
			state.data !== undefined && isActiveReview(state.data.status) ? ACTIVE_REVIEW_POLL_MS : false,
	});
	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);
	const current = reviewQuery.data;
	const keepsReview = keepsLastRead(reviewQuery);
	const review = reviewQuery.isError && !keepsReview ? undefined : current;
	const queryClient = useQueryClient();
	const lineageOptions = getReviewLineageOptions({
		path: { workspaceSlug },
		query: target ?? { kind: "REVIEW" },
	});
	const key = hashKey(lineageOptions.queryKey);
	// Feedback can settle after execution; refresh the same selected chain once when its review ends.
	const settled = current !== undefined && !isActiveReview(current.status);
	const previous = useRef<{ key: string; reviewId: string; settled: boolean } | undefined>(
		undefined,
	);
	useEffect(() => {
		const before = previous.current;
		previous.current =
			reviewId === undefined || current === undefined ? undefined : { key, reviewId, settled };
		if (before?.key === key && before.reviewId === reviewId && !before.settled && settled) {
			void queryClient.invalidateQueries({ queryKey: lineageOptions.queryKey, exact: true });
		}
	});
	return { reviewQuery, review, keepsReview };
}

function TraceLevelRead({
	workspaceSlug,
	nested,
	path,
	record,
	onOpen,
}: LevelReadProps & {
	record: RecordRef;
	onOpen: (record: RecordRef) => void;
}) {
	const practiceFilter: TraceFilter =
		record.kind === "practice" ? { kind: "practice", practiceSlug: record.id } : ALL_STEPS;
	const [display, setDisplay] = useTraceDisplay();
	const [filter, setFilter] = useState<TraceFilter>(practiceFilter);
	const labelEvent = useEventLabel(workspaceSlug);

	const newestOptions = listReviewChecksOptions({
		path: { workspaceSlug },
		query: { practiceSlug: record.id, size: 1 },
	});
	const newestQuery = useQuery({
		...newestOptions,
		queryFn: record.kind === "practice" ? newestOptions.queryFn : skipToken,
	});
	const newest = newestQuery.data?.content[0];
	const practicesOptions = listPracticesOptions({ path: { workspaceSlug } });
	const practices = useQuery({
		...practicesOptions,
		queryFn: record.kind === "practice" ? practicesOptions.queryFn : skipToken,
	}).data;

	const { itemId, traced, askChain } = useRecordedItem(workspaceSlug, record);
	const target = askChain ? lineageTarget(record, newest?.id) : undefined;
	const lineage = useReviewLineage(workspaceSlug, target);
	const { administrationWorkspace, administrationWorkspaceSlug, workspaces } = useWorkspaceAccess();
	const practicesEnabled =
		administrationWorkspaceSlug === workspaceSlug
			? administrationWorkspace?.practicesEnabled
			: workspaces.find((workspace) => workspace.workspaceSlug === workspaceSlug)?.practicesEnabled;

	let chain: TraceChainState = { status: "none" };
	if (lineage !== undefined) {
		chain = lineage;
	} else if (record.kind === "practice" && newestQuery.isPending) {
		chain = { status: "loading" };
	} else if (itemId !== undefined) {
		if (traced.isPending) {
			chain = { status: "loading" };
		} else if (traced.isSuccess) {
			const event = latestEvent(traced.data);
			if (event !== undefined) {
				chain = {
					status: "unreviewed",
					item: traced.data.item,
					event,
					eventLabel: labelEvent(event.name),
				};
			}
		}
	}

	const ready = chain.status === "ready" ? chain.lineage : undefined;
	const reviewId = ready?.nodes.find((node) => node.kind === "REVIEW")?.review?.id;
	const { reviewQuery, review, keepsReview } = useTraceReview(workspaceSlug, target, reviewId);
	let refreshFailure: RefreshFailure | undefined = keepsReview
		? combineReadFailures([reviewQuery])
		: undefined;
	if (lineage?.status === "ready" && lineage.refreshFailure !== undefined) {
		if (review !== undefined && review.contentState !== "SHOWN") {
			// The review's content ended after this trace was read.
			chain = { status: "error", ...lineage.refreshFailure };
		} else {
			refreshFailure = lineage.refreshFailure;
		}
	}
	if (chain.status === "ready" && !keepsReview) {
		chain = combineReadFailures([reviewQuery]) ?? chain;
	}
	const practice = practices?.find((candidate) => candidate.slug === record.id);
	return (
		<TraceLevel
			nested={nested}
			path={path}
			title={traceTitle(
				record,
				ready,
				(practice && practiceName(practice)) ?? newest?.practiceName,
			)}
			description={traceDescription(record)}
			chain={chain}
			refreshFailure={chain.status === "ready" ? refreshFailure : undefined}
			here={hereOf(record, newest?.id, ready)}
			onOpen={onOpen}
			display={display}
			onDisplayChange={setDisplay}
			filter={filter}
			onFilterChange={setFilter}
			workRecord={record.kind === "item" ? record : undefined}
			practicesEnabled={practicesEnabled}
			review={review}
			origin={review?.origin}
		/>
	);
}

// ------------------------------------------------------------------------------------------------
// The record sheets
// ------------------------------------------------------------------------------------------------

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
	const options = getPracticeTrialOptions({ path: { workspaceSlug, trialId: reviewId } });
	// The trial read checks the requester and retention. A cached answer cannot stand in for that check.
	const trial = useQuery({
		...options,
		queryFn: readTrial ? options.queryFn : skipToken,
		staleTime: 0,
		gcTime: 0,
		retry: false,
		refetchOnMount: "always",
	});
	const checked =
		readTrial && trial.isFetchedAfterMount && trial.isSuccess && trial.data.id === reviewId
			? trial.data
			: undefined;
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
			(state.data?.content.length ?? 0) > 0 ? ACTIVE_REVIEW_POLL_MS : false,
	});
	const otherActive = (activeQuery.data?.content.length ?? 0) > 0;
	return (
		<ReviewLevel
			trial={checked}
			callDetail={callDetail}
			{...props}
			{...controller}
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
	const query = useQuery(getReviewProblemOptions({ path: { workspaceSlug, problemId } }));
	return (
		<ProblemLevel
			{...props}
			problem={panelState(query, (problem) => ({ status: "ready" as const, problem }))}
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
		...getItemTraceOptions({ path: { workspaceSlug, itemId } }),
		retry: false,
		refetchInterval: (check) => (reviewing(check.state.data) ? ACTIVE_REVIEW_POLL_MS : false),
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
				? ACTIVE_REVIEW_POLL_MS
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
