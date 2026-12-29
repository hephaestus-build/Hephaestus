import { createFileRoute, Link, Navigate, notFound } from "@tanstack/react-router";
import { z } from "zod";
import { costText } from "@/areas/reviews/admin/practice-reviews/review-usage";
import { firstReviewFailure, ReviewTimeline } from "@/areas/reviews/review-page/ReviewTimeline";

import type {
	FollowedItemTrace,
	ItemRef,
	ReviewDetail,
	ReviewRef,
	ReviewTraceContent,
} from "@/api/types.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";
import {
	practiceReviewsSearchSchema,
	reviewLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewActions } from "@/areas/reviews/admin/practice-reviews/ReviewActions";
import { ReviewCalls } from "@/areas/reviews/admin/practice-reviews/ReviewCalls";
import {
	ReviewHistory,
	ReviewTechnicalDetails,
} from "@/areas/reviews/admin/practice-reviews/ReviewLevel";
import { ReviewSteps } from "@/areas/reviews/admin/practice-reviews/ReviewSteps";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import {
	caseCalls,
	caseContext,
	caseResults,
	ownCaseResults,
	type ReviewCaseContext,
} from "@/areas/reviews/review-page/review-case-model";
import { ReviewComparison } from "@/areas/reviews/review-page/ReviewComparison";
import { ReviewPage, type ReviewPageProps } from "@/areas/reviews/review-page/ReviewPage";
import { withheldContentWords } from "@/areas/reviews/vocabulary/review-content-state";
import {
	REVIEW_STEP_REASON_SENTENCES,
	REVIEW_STEP_STATE_DEFS,
	UNKNOWN_STEP_REASON,
} from "@/areas/reviews/vocabulary/review-step-defs";
import { feedbackSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageBack } from "@/components/patterns/details/PageBack";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	countReviewOutcomes,
	hasReviewOutcome,
	type OutcomeFilter,
} from "@/components/practice-vocabulary/review-outcome-counts";
import {
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	isActiveReview,
} from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useIsMobile } from "@/hooks/use-mobile";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { accountName } from "@/lib/account-name";
import { durationBetween, durationText, formatCalendarDate } from "@/lib/dates";
import { ITEM_KIND, reviewedWorkVersion, workFeedbackDestinationNote } from "@/lib/item-kinds";
import { pageHead } from "@/lib/page-title";
import { isProblemType, problemStatusOf } from "@/lib/problem-detail";
import { useSearchPatch, useSearchState } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";

import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import {
	OwnReviewFeedback,
	ReviewQuoteComparison,
	usePreviousReviewTrace,
	TraceEntryRead,
	useReviewChanges,
	useOwnReviewSteps,
	useReviewPageReads,
} from "./-review-page-reads";
import { OwnCaseEvidence, ReviewCaseEvidence } from "./-ReviewCaseEvidence";
import { ReviewLineageRead } from "./-ReviewLineageRead";
import { StaffReviewFeedback } from "./-StaffReviewFeedback";
import { PracticeReviewDrawer } from "./admin/practices/reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./admin/practices/reviews/-use-review-record-drawer";

const uuid = z.guid();
const reviewSearch = reportSearchSchema.extend({
	mine: z.literal(true).optional().catch(undefined),
	result: uuid.optional().catch(undefined),
	workflowTab: z.enum(["path", "step"]).optional().catch(undefined),
	step: z.string().min(1).max(128).optional().catch(undefined),
	quote: z.string().min(1).max(1024).optional().catch(undefined),
	view: z.enum(["evidence", "workflow", "feedback", "changes"]).optional().catch(undefined),
	outcome: z
		.enum(["MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE"])
		.optional()
		.catch(undefined),
	detail: practiceReviewsSearchSchema.shape.detail,
});

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/reviews/$reviewId")({
	validateSearch: reviewSearch,
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	beforeLoad: ({ params }) => {
		if (!uuid.safeParse(params.reviewId).success) {
			throw notFound();
		}
	},
	head: pageHead("Review"),
	remountDeps: ({ params }) => params,
	component: ReviewRoute,
});

function visibleSteps(steps: ReturnType<typeof useReviewPageReads>["steps"]) {
	return steps?.status === "ready" && steps.data.contentState === "SHOWN"
		? steps.data.steps
		: undefined;
}
function reviewOverview(
	own: FollowedItemTrace | undefined,
	review: ReviewDetail | undefined,
	trace: ReviewTraceContent | null | undefined,
	steps: ReturnType<typeof visibleSteps>,
	step: string | undefined,
	result: string | undefined,
) {
	const calls = caseCalls(trace);
	const failed = review?.status === "FAILED";
	const firstFailure = firstReviewFailure(calls, steps);
	const running = [...(calls ?? [])].reverse().find((call) => call.status === "RUNNING");
	const current = [...(steps ?? [])].reverse().find((entry) => entry.state === "RUNNING");
	const agents = calls?.filter((call) => call.kind === "AGENT").length ?? 0;
	let workflow: string | undefined;
	if (running || current) {
		workflow =
			running?.label ??
			current?.label ??
			current?.practice?.name ??
			current?.name ??
			"Agent running";
	} else if (agents > 0) {
		workflow = agents === 1 ? "1 agent call" : `${agents} agent calls`;
	} else if (steps && steps.length > 0) {
		workflow = steps.length === 1 ? "1 step" : `${steps.length} steps`;
	}
	let results: ReviewPageProps["results"];
	if (own) {
		results = ownCaseResults(own.results, caseContext(own));
	} else if (trace && review) {
		results = caseResults(review.practices, trace.results.shown, caseContext(trace));
	}
	const defaultView: ReviewPageProps["view"] =
		failed && result === undefined ? "workflow" : "evidence";
	return {
		results,
		calls,
		workflow,
		defaultView,
		focus: step ?? (failed ? firstFailure : undefined),
		failure: review?.stopReason == null ? undefined : reviewStopReasonSentence(review.stopReason),
	};
}

function hasTimeline(calls: ReturnType<typeof caseCalls>, steps: ReturnType<typeof visibleSteps>) {
	return (calls?.length ?? 0) > 0 || (steps?.length ?? 0) > 0;
}

function ReviewRoute() {
	const path = Route.useParams();
	const { workspaceSlug } = path;
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const { result, step, quote } = search;
	const access = useWorkspaceAccess();
	const { member, staff, admin } = currentReviewReaders(access, search.mine);
	const drawer = useReviewRecordDrawer();
	const reads = useReviewPageReads(path, member, admin, staff);
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => false });
	const own = member && reads.own.status === "ready" ? reads.own.data : undefined;
	const detail = admin && reads.admin.status === "ready" ? reads.admin.data : undefined;
	const visibleStaff = staff && detail?.contentState === "SHOWN" ? detail : undefined;
	const technicalReview = visibleStaff?.audience === "PERSONAL" ? undefined : visibleStaff;
	const trace = reads.trace?.status === "ready" ? reads.trace.data.content : undefined;
	const staffContext = caseContext(trace);
	const context = own === undefined ? staffContext : caseContext(own);
	const needsPasskey =
		admin && reads.admin.status === "error" && isProblemType(reads.admin.error, "passkey-required");
	const item = own?.item ?? (detail?.contentState === "SHOWN" ? detail.item : undefined);
	const personalList = own !== undefined || !admin;
	const back = (
		<PageBack
			parent={{
				path: `/w/${encodeURIComponent(workspaceSlug)}/${personalList ? "work/reviews" : "reviews"}`,
				name: personalList ? "Reviews of your work" : "All reviews",
			}}
		/>
	);
	const state = reviewPageState(reads, own, detail, admin, needsPasskey);
	const active = state.status === "ready" && isActiveReview(state.reviewStatus);
	const history = useReviewHistory(
		path,
		item,
		own !== undefined,
		technicalReview !== undefined && technicalReview.kind !== "SCAN",
	);
	const steps = visibleSteps(reads.steps);
	const { results, calls, focus, defaultView, workflow, failure } = reviewOverview(
		own,
		technicalReview,
		trace,
		steps,
		step,
		result,
	);
	const actions = reviewActions(
		item,
		state,
		request,
		active && detail !== undefined ? <ReviewActions {...reads.cancel} /> : undefined,
	);
	if (detail?.kind === "SCAN") {
		return (
			<Navigate
				to="/w/$workspaceSlug/reviews/$reviewId/report"
				params={path}
				search={search}
				replace
			/>
		);
	}
	return (
		<ReviewPage
			state={state}
			view={search.view ?? defaultView}
			summaries={{
				changes: changeSummary(history, state),
				feedback: deliverySummary(technicalReview, own),
				workflow: active ? runningSummary(workflow, history) : workflow,
			}}
			failure={failure}
			results={results}
			selectedResult={result}
			onResult={(id) => {
				void setSearch((previous) => ({
					...previous,
					view: "evidence",
					result: id,
					quote: undefined,
					step: undefined,
				}));
			}}
			onViewChange={(view) => {
				void setSearch((previous) => ({ ...previous, view }), {
					replace: search.view !== undefined && search.view !== "evidence",
				});
			}}
			outcome={search.outcome}
			renderOutcome={(outcome) => (
				<Link
					to="."
					search={(previous) => ({
						...previous,
						outcome: outcome === previous.outcome ? undefined : outcome,
						result: undefined,
						quote: undefined,
						step: undefined,
						view: "evidence",
					})}
					resetScroll={false}
				/>
			)}
			back={back}
			work={
				item === undefined ? undefined : (
					<Link to="/w/$workspaceSlug/work/$itemId" params={{ workspaceSlug, itemId: item.id }} />
				)
			}
			actions={actions}
			workflowTab={search.workflowTab ?? (focus === undefined ? "path" : "step")}
			onWorkflowTab={(workflowTab) => {
				void setSearch((previous) => ({ ...previous, workflowTab }), { replace: true });
			}}
			timeline={
				technicalReview &&
				hasTimeline(calls, steps) && (
					<ReviewTimeline
						createdAt={technicalReview.createdAt}
						practiceNames={Object.fromEntries(
							technicalReview.practices.map((practice) => [
								practice.practiceSlug,
								practice.practiceName,
							]),
						)}
						calls={calls}
						steps={steps}
						selected={focus}
						onSelect={(id) => {
							void setSearch((previous) => ({
								...previous,
								view: "workflow",
								workflowTab: "step",
								step: id,
							}));
						}}
					/>
				)
			}
			practices={(outcome) => (
				<CasePractices
					workspaceSlug={workspaceSlug}
					outcome={outcome}
					selected={result}
					selectedPlace={quote}
					context={context}
					own={own}
					detail={detail}
					trace={trace ?? undefined}
					traceState={reads.trace}
					author={reads.author?.name}
					reviewId={path.reviewId}
					steps={reads.steps}
				/>
			)}
			workflow={
				<CaseWorkflow
					path={path}
					own={own}
					review={technicalReview}
					reads={reads}
					stepId={focus}
					context={staffContext}
				/>
			}
			feedback={<CaseFeedback path={path} own={own} item={item} trace={trace ?? undefined} />}
			changes={
				item && (
					<ReviewChanges
						history={history}
						path={path}
						item={item}
						own={own !== undefined}
						staff={technicalReview !== undefined}
						state={state}
						ownCase={own}
						trace={trace}
					/>
				)
			}
			admin={
				<CaseActions
					path={path}
					needsPasskey={needsPasskey}
					canDraw={detail !== undefined && staff}
					drawer={drawer}
					accepted={request.accepted?.reviewId}
				/>
			}
		/>
	);
}

function currentReviewReaders(access: ReturnType<typeof useWorkspaceAccess>, mine?: boolean) {
	const member = access.role !== undefined && access.error === undefined;
	return {
		member,
		staff: mine !== true && member && hasMinimumWorkspaceRole(access.role, "ADMIN"),
		admin: !(mine === true && member) && access.isAdmin && access.error === undefined,
	};
}

function reviewActions(
	item: ItemRef | undefined,
	state: ReviewPageProps["state"],
	request: ReturnType<typeof useRequestPracticeReview>,
	cancel: ReviewPageProps["actions"],
) {
	if (
		state.status !== "ready" ||
		!item ||
		isActiveReview(state.reviewStatus) ||
		!REVIEWABLE_ON_DEMAND.has(item.kind)
	) {
		return cancel;
	}
	const retry = state.reviewStatus === "FAILED";
	const label = retry ? "Run again" : "Review again";
	return (
		<Button
			variant={retry ? "default" : "outline"}
			pending={request.asking !== undefined}
			onClick={() => request.ask(item.id)}
		>
			{request.asking === undefined ? label : "Requesting review…"}
		</Button>
	);
}

function reviewPageState(
	reads: ReturnType<typeof useReviewPageReads>,
	own: FollowedItemTrace | undefined,
	detail: ReviewDetail | undefined,
	admin: boolean,
	needsPasskey: boolean,
): ReviewPageProps["state"] {
	if (own !== undefined) {
		return {
			status: "ready",
			item: own.item,
			origin: own.review.origin,
			createdAt: own.review.createdAt,
			reviewStatus: own.live.status,
			...reviewVersion(own.review.item, own.review.itemVersion),
			elapsed: elapsed(own.review.createdAt, own.review.completedAt),
			outcomes: own.results.length === 0 ? undefined : countReviewOutcomes(own.results),
			practiceProgress: planProgress(
				new Set(own.results.map(({ practiceSlug }) => practiceSlug)).size,
				new Set([
					...own.live.practices.map(({ slug }) => slug),
					...own.results.map(({ practiceSlug }) => practiceSlug),
				]).size,
			),
		};
	}
	if (detail !== undefined) {
		const visible = detail.contentState === "SHOWN";
		return {
			status: "ready",
			item: detail.contentState === "SHOWN" ? detail.item : undefined,
			origin: detail.origin,
			createdAt: detail.createdAt,
			reviewStatus: detail.status,
			...(visible ? reviewVersion(detail.item, detail.itemVersion) : {}),
			reviewedVersion: visible
				? reviewVersion(detail.item, detail.itemVersion).reviewedVersion
				: undefined,
			elapsed: visible ? elapsed(detail.createdAt, detail.completedAt) : undefined,
			cost: visible && detail.cost.priced ? costText(detail.cost, detail.usage) : undefined,
			startedBy: detail.requestedBy
				? `Requested by ${accountName(detail.requestedBy)}`
				: reads.startedBy,
			files: fileSummary(reads.fileCount),
			outcomes:
				visible && detail.audience !== "PERSONAL" ? (detail.results ?? undefined) : undefined,
			practiceProgress:
				visible && detail.audience !== "PERSONAL"
					? planProgress(
							detail.practices.filter((entry) => hasReviewOutcome(entry.results)).length,
							detail.practices.length,
						)
					: undefined,
		};
	}
	if (needsPasskey) {
		return { status: "locked" };
	}
	const read = admin ? reads.admin : reads.own;
	return read.status === "ready" ? { status: "loading" } : read;
}

function AdminTrace({
	path,
	review,
	reads,
	stepId,
	context,
}: {
	path: { workspaceSlug: string; reviewId: string };
	review: ReviewDetail;
	reads: ReturnType<typeof useReviewPageReads>;
	stepId: string | undefined;
	context: ReviewCaseContext | undefined;
}) {
	const { steps, trace } = reads;
	const content = trace?.status === "ready" ? trace.data.content : undefined;
	const calls = caseCalls(content);
	const patchSearch = useSearchPatch<{ step: string | undefined; workflowTab: "path" | "step" }>();
	const mobile = useIsMobile();
	const selectedCall = calls?.find((call) => call.id === stepId);
	const focused =
		calls === undefined && steps?.status === "ready" && steps.data.contentState === "SHOWN"
			? steps.data.steps.find(({ id }) => id === stepId)
			: undefined;
	const related = (call: string) => (
		<CallEvidenceLinks call={call} review={review} content={content} context={context} />
	);
	return (
		<>
			<Section
				title="How this review ran"
				actions={
					<Button
						variant="outline"
						size="sm"
						render={<DetailStackLink entry={reviewLevel(review.id)} single />}
					>
						Review record
					</Button>
				}
			>
				{calls !== undefined && (
					<ReviewCalls
						state={{
							status: "ready",
							calls: mobile && selectedCall ? [selectedCall] : calls,
						}}
						names={{
							people: context?.people ?? {},
							practices: Object.fromEntries(
								review.practices.map(({ practiceSlug, practiceName }) => [
									practiceSlug,
									practiceName,
								]),
							),
						}}
						detail={{
							selected: stepId,
							onSelect: (step) =>
								patchSearch({ step, workflowTab: step === undefined ? "path" : "step" }),
							renderRelated: related,
						}}
					/>
				)}
				{focused !== undefined && (
					<Section level={3} title={focused.label ?? focused.practice?.name ?? focused.name}>
						<div className="flex flex-wrap items-center gap-2 text-sm">
							<StatusBadge def={definitionFor(REVIEW_STEP_STATE_DEFS, focused.state)} />
							{focused.reason !== null && (
								<span>
									{definitionFor(REVIEW_STEP_REASON_SENTENCES, focused.reason, UNKNOWN_STEP_REASON)}
								</span>
							)}
						</div>
						{focused.contents === "STORED" ? (
							<TraceEntryRead path={{ ...path, stepId: focused.id }} />
						) : (
							<p>The trace entry is unavailable.</p>
						)}
						{related(focused.id)}
					</Section>
				)}
				{calls === undefined && (
					<Collapsible>
						<CollapsibleSummary>Workflow log</CollapsibleSummary>
						<CollapsibleContent className="space-y-4">
							{steps?.status === "loading" && (
								<Skeleton
									aria-busy="true"
									aria-label="Loading workflow log"
									className="h-28 w-full"
								/>
							)}
							{steps?.status === "ready" && steps.data.contentState === "SHOWN" && (
								<ReviewSteps
									state={{ status: "ready", steps: steps.data.steps }}
									onInspect={(step) => patchSearch({ step: step.id, workflowTab: "step" })}
								/>
							)}
							{steps?.status === "ready" &&
								steps.data.contentState === "SHOWN" &&
								steps.data.steps.length === 0 && <p>No steps were recorded.</p>}
							{steps?.status === "ready" && steps.data.contentState !== "SHOWN" && (
								<p>{withheldContentWords(steps.data.contentState)}</p>
							)}
							{steps?.status === "error" && problemStatusOf(steps.error) !== 404 && (
								<QueryErrorAlert {...steps} title="We could not load the workflow log" />
							)}
						</CollapsibleContent>
					</Collapsible>
				)}
				{trace?.status === "error" && problemStatusOf(trace.error) !== 404 && (
					<QueryErrorAlert {...trace} title="We could not load the results" />
				)}
				<Collapsible>
					<CollapsibleSummary>Review history and delivery</CollapsibleSummary>
					<CollapsibleContent>
						<ReviewLineageRead workspaceSlug={path.workspaceSlug} review={review} />
					</CollapsibleContent>
				</Collapsible>
			</Section>
			<ReviewTechnicalDetails
				workspaceSlug={path.workspaceSlug}
				review={review}
				history={
					<ReviewHistory
						review={review}
						trace={trace?.status === "ready" ? trace.data : undefined}
					/>
				}
			/>
		</>
	);
}

function CallEvidenceLinks({
	call,
	review,
	content,
	context,
}: {
	call: string;
	review: ReviewDetail;
	content: ReviewTraceContent | null | undefined;
	context: ReviewCaseContext | undefined;
}) {
	const links = caseResults(review.practices, content?.results.shown ?? [], context).flatMap(
		(result) =>
			(result.context?.places ?? []).flatMap(({ id, path, label, call: from }) =>
				from === call && id !== undefined
					? [{ resultId: result.id, id, label: `${label ?? path} · ${result.practiceName}` }]
					: [],
			),
	);
	if (links.length === 0) {
		return null;
	}
	return (
		<Section level={4} title="Evidence from this call">
			<ul className="space-y-1">
				{links.map(({ resultId, id, label }) => (
					<li key={`${resultId}:${id}`}>
						<InlineLink
							render={
								<Link
									to="."
									resetScroll
									search={{ view: "evidence", result: resultId, quote: id, step: call }}
								/>
							}
						>
							{label}
						</InlineLink>
					</li>
				))}
			</ul>
		</Section>
	);
}

interface CasePracticesProps {
	workspaceSlug: string;
	own: FollowedItemTrace | undefined;
	detail: ReviewDetail | undefined;
	trace: ReviewTraceContent | undefined;
	traceState: ReturnType<typeof useReviewPageReads>["trace"];
	selected: string | undefined;
	selectedPlace: string | undefined;
	context: ReviewCaseContext | undefined;
	outcome: OutcomeFilter | undefined;
	author: string | undefined;
	reviewId: string;
	steps: ReturnType<typeof useReviewPageReads>["steps"];
}

function CasePractices({
	workspaceSlug,
	own,
	detail,
	trace,
	traceState,
	selected,
	selectedPlace,
	context,
	outcome,
	author,
	reviewId,
	steps,
}: CasePracticesProps) {
	if (own !== undefined) {
		return (
			<OwnCaseEvidence
				key={outcome}
				workspaceSlug={workspaceSlug}
				item={own}
				context={context}
				selected={selected}
				outcome={outcome}
			/>
		);
	}
	if (detail === undefined) {
		return <p>Evidence is unavailable.</p>;
	}
	if (detail.audience === "PERSONAL") {
		return <p>Only {author ?? "the person"} can read the results.</p>;
	}
	const withheld = withheldContentWords(detail.contentState);
	if (withheld !== undefined) {
		return <p>{withheld}</p>;
	}
	if (trace === undefined) {
		if (traceState?.status === "loading") {
			return <Skeleton className="h-28 w-full" aria-label="Loading evidence" aria-busy="true" />;
		}
		if (traceState?.status === "error") {
			return <QueryErrorAlert {...traceState} title="We could not load the evidence" />;
		}
		return <p>Evidence is unavailable.</p>;
	}
	return (
		<ReviewCaseEvidence
			key={outcome}
			practices={detail.practices}
			stopReason={detail.stopReason}
			results={caseResults(detail.practices, trace.results.shown, context)}
			context={context}
			selectedPlace={selectedPlace}
			total={trace.results.total}
			outcome={outcome}
			selected={selected}
			workspaceSlug={workspaceSlug}
			renderCall={(id) => (
				<InlineLink
					render={
						<Link
							to="."
							resetScroll
							search={(previous) => ({
								...previous,
								view: "workflow",
								workflowTab: "step",
								step: id,
							})}
						/>
					}
				>
					Agent call
				</InlineLink>
			)}
			renderWorkflow={(practiceSlug) => {
				const step =
					steps?.status === "ready" && steps.data.contentState === "SHOWN"
						? steps.data.steps.find(
								(entry) => entry.practice?.slug === practiceSlug && entry.contents === "STORED",
							)
						: undefined;
				return step === undefined ? null : (
					<InlineLink
						render={
							<Link
								to="."
								resetScroll
								search={(previous) => ({
									...previous,
									step: step.id,
									view: "workflow",
									workflowTab: "step",
								})}
							/>
						}
					>
						Open step in Workflow
					</InlineLink>
				);
			}}
			renderFeedback={(result) =>
				trace.feedback.onWork.some((piece) => piece.resultIds.includes(result.id)) && (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/reviews/$reviewId"
								params={{ workspaceSlug, reviewId }}
								resetScroll
								search={{ view: "feedback", result: result.id }}
							/>
						}
					>
						Feedback on the work
					</InlineLink>
				)
			}
		/>
	);
}

function CaseFeedback({
	path,
	own,
	item,
	trace,
}: {
	path: { workspaceSlug: string; reviewId: string };
	own: FollowedItemTrace | undefined;
	item: ItemRef | undefined;
	trace: ReviewTraceContent | undefined;
}) {
	const destinationNote = item === undefined ? undefined : workFeedbackDestinationNote(item);
	if (own !== undefined) {
		return (
			<div className="space-y-3">
				{destinationNote !== undefined && <p>{destinationNote}</p>}
				<OwnReviewFeedback review={own.review} onlyPrivate={destinationNote !== undefined} />
				<InlineLink
					render={
						<Link
							to="/w/$workspaceSlug/work/$itemId"
							params={{ workspaceSlug: path.workspaceSlug, itemId: own.item.id }}
						/>
					}
				>
					Feedback on your work
				</InlineLink>
			</div>
		);
	}
	return <StaffReviewFeedback {...path} trace={trace} destinationNote={destinationNote} />;
}

function useReviewHistory(
	path: { workspaceSlug: string; reviewId: string },
	item: ItemRef | undefined,
	own: boolean,
	staff: boolean,
) {
	const reads = useReviewChanges(path, item?.id ?? "", own, staff);
	const history = reads.status === "ready" ? reads.reviews : [];
	const present = history.find(({ review }) => review.id === path.reviewId);
	const earlier = history
		.filter(
			({ review }) =>
				review.id !== path.reviewId &&
				present !== undefined &&
				review.createdAt < present.review.createdAt,
		)
		.sort((left, right) => right.review.createdAt.getTime() - left.review.createdAt.getTime());
	const previous = present === undefined ? undefined : earlier[0];
	const priorTrace = usePreviousReviewTrace(path.workspaceSlug, previous?.review.id, staff && !own);
	return { reads, present, earlier, previous, priorTrace };
}

function runningSummary(step: string | undefined, history: ReturnType<typeof useReviewHistory>) {
	const durations = history.earlier
		.flatMap(({ review }) =>
			review.status === "COMPLETE" && review.completedAt && review.completedAt >= review.createdAt
				? [(review.completedAt.getTime() - review.createdAt.getTime()) / 1000]
				: [],
		)
		.slice(0, 5)
		.sort((a, b) => a - b);
	const middle = Math.floor(durations.length / 2);
	const high = durations[middle];
	const low = durations[durations.length - 1 - middle];
	if (durations.length < 3 || high === undefined || low === undefined) {
		return step;
	}
	return [
		step,
		`Median of ${durations.length} previous reviews of this work was ${durationText((high + low) / 2)}`,
	]
		.filter(Boolean)
		.join(" · ");
}

function changeSummary(
	history: ReturnType<typeof useReviewHistory>,
	current: ReviewPageProps["state"],
) {
	if (current.status !== "ready") {
		return;
	}
	if (history.reads.status === "loading") {
		return "Loading earlier reviews…";
	}
	if (!history.present) {
		return;
	}
	if (!history.previous) {
		return "First recorded review";
	}
	const earlier = history.priorTrace.data?.content?.results;
	const results =
		history.previous.results ??
		(earlier?.total === earlier?.shown.length ? earlier?.shown : undefined);
	if (
		results === undefined ||
		!current.outcomes ||
		results.length === 0 ||
		isActiveReview(current.reviewStatus)
	) {
		return "Previous review available";
	}
	const before = countReviewOutcomes(results);
	const after = current.outcomes;
	if (before.notMet !== after.notMet) {
		return `${before.notMet} not met before, ${after.notMet} now`;
	}
	if (before.met !== after.met) {
		return `${before.met} met before, ${after.met} now`;
	}
	return "Same number met and not met";
}

function deliverySummary(review: ReviewDetail | undefined, own: FollowedItemTrace | undefined) {
	if (review) {
		const { delivered, failed, withheld, unconfirmed, ready } = review.feedback;
		const counts = [
			delivered > 0 && `${delivered} delivered`,
			failed > 0 && `${failed} failed`,
			withheld > 0 && `${withheld} withheld`,
			unconfirmed > 0 && `${unconfirmed} unconfirmed`,
			ready > 0 && `${ready} ready`,
		].filter(Boolean);
		if (counts.length > 0) {
			return counts.join(", ");
		}
	}
	const decision = own?.review.feedbackAfterReview ?? review?.feedbackAfterReview;
	return feedbackSentence(decision, "work") ?? feedbackSentence(decision, "personal");
}

function ReviewChanges({
	history,
	path,
	item,
	own,
	staff,
	state,
	ownCase,
	trace,
}: {
	history: ReturnType<typeof useReviewHistory>;
	path: { workspaceSlug: string; reviewId: string };
	item: ItemRef;
	own: boolean;
	staff: boolean;
	state: ReviewPageProps["state"];
	ownCase: FollowedItemTrace | undefined;
	trace: ReviewTraceContent | null | undefined;
}) {
	const { reads, present, earlier, previous, priorTrace } = history;
	const currentVersion = state.status === "ready" ? state.reviewedVersion : undefined;
	const work = (
		<InlineLink
			render={
				<Link
					to="/w/$workspaceSlug/work/$itemId"
					params={{ workspaceSlug: path.workspaceSlug, itemId: item.id }}
				/>
			}
		>
			Open the work and its history
		</InlineLink>
	);
	if (!own && !staff) {
		return work;
	}
	if (reads.status === "loading") {
		return (
			<Skeleton className="h-20 w-full" aria-label="Loading earlier reviews" aria-busy="true" />
		);
	}
	if (reads.status === "error") {
		return <QueryErrorAlert {...reads} title="We could not load reviews of this work" />;
	}
	return (
		<div className="space-y-4">
			{work}
			{present !== undefined && (
				<Section title="Compared with the previous review">
					{previous !== undefined &&
						item.kind === ITEM_KIND.document &&
						previous.review.itemVersion != null &&
						present.review.itemVersion != null && (
							<p className="mb-3">
								{previous.review.itemVersion === present.review.itemVersion
									? "Both reviews read the same document revision."
									: "The document changed between these reviews."}
							</p>
						)}
					{previous === undefined ? (
						<p>No earlier review is recorded here.</p>
					) : (
						<dl className="grid gap-3 sm:grid-cols-2">
							{[previous, present].map(({ review, results }) => (
								<div key={review.id} className="space-y-2 rounded-md border p-3">
									<dt className="font-medium">
										{review.id === path.reviewId ? "This review" : "Previous review"}
									</dt>
									<dd className="space-y-2">
										<ReviewHistoryLink
											own={own}
											workspaceSlug={path.workspaceSlug}
											review={review}
										/>
										<div className="flex flex-wrap items-center gap-2">
											<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, review.status)} />
											{review.id === path.reviewId && currentVersion !== undefined ? (
												<span>Version {currentVersion}</span>
											) : (
												historyVersion(review)
											)}
										</div>
										{results !== undefined && results.length > 0 && (
											<p>
												{countReviewOutcomes(results).met} met ·{" "}
												{countReviewOutcomes(results).notMet} not met
											</p>
										)}
									</dd>
								</div>
							))}
						</dl>
					)}
				</Section>
			)}
			{previous !== undefined && (
				<Section title="Results by practice">
					<ComparedResults
						workspaceSlug={path.workspaceSlug}
						own={ownCase}
						ownPrior={previous.results}
						trace={trace}
						priorTrace={priorTrace}
					/>
				</Section>
			)}
			{earlier.length > (previous === undefined ? 0 : 1) && (
				<Section title="Earlier reviews">
					<ItemGroup render={<ul />} variant="outline">
						{earlier.slice(previous === undefined ? 0 : 1).map(({ review }) => (
							<li className="flex flex-wrap items-center gap-3 px-4 py-2" key={review.id}>
								<ReviewHistoryLink own={own} workspaceSlug={path.workspaceSlug} review={review} />
								{historyVersion(review)}
							</li>
						))}
					</ItemGroup>
				</Section>
			)}
		</div>
	);
}

function ComparedResults({
	workspaceSlug,
	own,
	ownPrior,
	trace,
	priorTrace,
}: {
	workspaceSlug: string;
	own: FollowedItemTrace | undefined;
	ownPrior: FollowedItemTrace["results"] | undefined;
	trace: ReviewTraceContent | null | undefined;
	priorTrace: ReturnType<typeof usePreviousReviewTrace>;
}) {
	if (own === undefined && priorTrace.isPending) {
		return (
			<Skeleton className="h-20 w-full" aria-label="Loading earlier results" aria-busy="true" />
		);
	}
	const earlier = priorTrace.data?.content;
	if (own === undefined && (priorTrace.isError || earlier == null || trace == null)) {
		return <p>The previous results are unavailable to you.</p>;
	}
	const before =
		own === undefined
			? caseResults(earlier?.practices ?? [], earlier?.results.shown ?? [], caseContext(earlier))
			: ownCaseResults(ownPrior ?? [], undefined);
	const after =
		own === undefined
			? caseResults(trace?.practices ?? [], trace?.results.shown ?? [], caseContext(trace))
			: ownCaseResults(own.results, caseContext(own));
	return (
		<ReviewComparison
			before={before}
			after={after}
			renderQuotes={(previousResult, currentResult) => (
				<ReviewQuoteComparison
					workspaceSlug={workspaceSlug}
					before={previousResult}
					after={currentResult}
					staff={own === undefined}
				/>
			)}
		/>
	);
}

function historyVersion(review: ReviewRef) {
	const version = reviewedWorkVersion(review.item, review.itemVersion);
	return version === undefined ? null : <span>Version {version}</span>;
}

function ReviewHistoryLink({
	own,
	workspaceSlug,
	review,
}: {
	workspaceSlug: string;
	review: ReviewRef;
	own: boolean;
}) {
	return (
		<p>
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/reviews/$reviewId"
						params={{ workspaceSlug, reviewId: review.id }}
						search={{ mine: own || undefined }}
					/>
				}
			>
				{formatCalendarDate(review.createdAt)}
			</InlineLink>
		</p>
	);
}

function planProgress(done: number, planned: number) {
	if (planned === 0) {
		return;
	}
	return planned === 1
		? `${done} of 1 practice has a result`
		: `${done} of ${planned} practices have a result`;
}

function reviewVersion(item: ItemRef, version: string | undefined | null) {
	return {
		source: item.container,
		reviewedVersion: reviewedWorkVersion(item, version),
	};
}

function elapsed(created: Date, completed: Date | null | undefined) {
	return completed == null ? undefined : durationBetween(created, completed);
}

function CaseActions({
	path,
	needsPasskey,
	canDraw,
	drawer,
	accepted,
}: {
	path: { workspaceSlug: string; reviewId: string };
	needsPasskey: boolean;
	canDraw: boolean;
	drawer: ReturnType<typeof useReviewRecordDrawer>;
	accepted: string | undefined;
}) {
	return (
		<>
			{needsPasskey && (
				<Section title="Admin tools">
					<InlineAdminPasskey />
				</Section>
			)}
			{canDraw && <PracticeReviewDrawer workspaceSlug={path.workspaceSlug} {...drawer} />}
			{accepted !== undefined && (
				<ReviewRequestedNotice
					review={
						<Link
							to="/w/$workspaceSlug/reviews/$reviewId"
							params={{ workspaceSlug: path.workspaceSlug, reviewId: accepted }}
						/>
					}
				/>
			)}
		</>
	);
}

function CaseWorkflow({
	path,
	own,
	review,
	reads,
	stepId,
	context,
}: {
	path: { workspaceSlug: string; reviewId: string };
	own: FollowedItemTrace | undefined;
	review: ReviewDetail | undefined;
	reads: ReturnType<typeof useReviewPageReads>;
	stepId: string | undefined;
	context: ReviewCaseContext | undefined;
}) {
	if (review !== undefined) {
		return (
			<AdminTrace path={path} review={review} reads={reads} stepId={stepId} context={context} />
		);
	}
	if (own !== undefined) {
		return (
			<OwnWorkflow path={path} itemId={own.item.id} active={isActiveReview(own.live.status)} />
		);
	}
	return <p className="py-4 text-muted-foreground">The workflow log is unavailable to you.</p>;
}

function OwnWorkflow({
	path,
	itemId,
	active,
}: {
	path: { workspaceSlug: string; reviewId: string };
	itemId: string;
	active: boolean;
}) {
	const steps = useOwnReviewSteps(path, itemId, active);
	if (steps.status === "loading") {
		return <Skeleton className="h-16 w-full" aria-label="Loading workflow log" aria-busy="true" />;
	}
	if (steps.status === "error") {
		return <QueryErrorAlert {...steps} title="We could not load the workflow log" />;
	}
	if (steps.data.contentState !== "SHOWN") {
		return <p>{withheldContentWords(steps.data.contentState)}</p>;
	}
	if (steps.data.steps.length === 0) {
		return <p>No steps were recorded for the practices shown to you.</p>;
	}
	return <ReviewSteps state={{ status: "ready", steps: steps.data.steps }} />;
}

function fileSummary(count: number | null) {
	return count === null ? undefined : `${count} ${count === 1 ? "file" : "files"}`;
}
