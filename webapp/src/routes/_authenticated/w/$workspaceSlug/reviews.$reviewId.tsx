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
import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";
import { reviewDuration } from "@/areas/reviews/admin/practice-reviews/review-calls";
import {
	practiceReviewsSearchSchema,
	reviewLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewActions } from "@/areas/reviews/admin/practice-reviews/ReviewActions";
import { ReviewCallList } from "@/areas/reviews/admin/practice-reviews/ReviewCallList";
import {
	ReviewHistory,
	ReviewTechnicalDetails,
} from "@/areas/reviews/admin/practice-reviews/ReviewLevel";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { useSelectedReviewCall } from "@/areas/reviews/hooks/use-review-call-detail";
import { useReviewableWork } from "@/areas/reviews/hooks/use-reviewable-work";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import {
	caseContext,
	caseResults,
	evidencePlaceKey,
	ownCaseResults,
	type ReviewCaseContext,
} from "@/areas/reviews/review-page/review-case-model";
import { ReviewComparison } from "@/areas/reviews/review-page/ReviewComparison";
import { ReviewPage, type ReviewPageProps } from "@/areas/reviews/review-page/ReviewPage";
import { withheldContentWords } from "@/areas/reviews/vocabulary/review-content-state";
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
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { accountName } from "@/lib/account-name";
import { durationText, formatCalendarDate } from "@/lib/dates";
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
	useReviewChanges,
	useOwnReviewCalls,
	useReviewPageReads,
} from "./-review-page-reads";
import {
	PracticesWithoutResults,
	OwnCaseEvidence,
	ReviewCaseEvidence,
	placeLabel,
} from "./-ReviewCaseEvidence";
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
	view: z
		.enum(["evidence", "trace", "workflow", "feedback", "changes"])
		.optional()
		.catch(undefined),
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

function visibleCalls(journal: ReturnType<typeof useReviewPageReads>["calls"]) {
	return journal?.status === "ready" && journal.data.contentState === "SHOWN"
		? journal.data.calls
		: undefined;
}
function reviewOverview(
	own: FollowedItemTrace | undefined,
	review: ReviewDetail | undefined,
	trace: ReviewTraceContent | null | undefined,
	calls: ReturnType<typeof visibleCalls>,
	step: string | undefined,
	result: string | undefined,
	workflowTab: "path" | "step" | undefined,
) {
	const failed = review?.status === "FAILED";
	const firstFailure = firstReviewFailure(calls ?? []);
	const running = [...(calls ?? [])].reverse().find((call) => call.state === "RUNNING");
	const agents = calls?.filter((call) => call.kind === "AGENT").length ?? 0;
	let workflow: string | undefined;
	if (running) {
		workflow =
			running.startedAt === null
				? "Waiting to start"
				: (running.label ??
					running.phase ??
					(running.kind === "AGENT" ? "Agent running" : "Workflow running"));
	} else if (agents > 0) {
		workflow = agents === 1 ? "1 agent call" : `${agents} agent calls`;
	} else if (calls && calls.length > 0) {
		workflow = calls.length === 1 ? "1 step" : `${calls.length} steps`;
	}
	let results: ReviewPageProps["results"];
	if (own) {
		results = ownCaseResults(own.results, caseContext(own));
	} else if (trace && review) {
		results = caseResults(review.practices, trace.results.shown, caseContext(trace));
	}
	const defaultView: ReviewPageProps["view"] =
		(failed || (review && isActiveReview(review.status) && (results?.length ?? 0) === 0)) &&
		result === undefined
			? "workflow"
			: "evidence";
	return {
		results,
		unanswered: review && !own && results && results.length > 0 && (
			<PracticesWithoutResults review={review} results={results} />
		),
		workflow,
		defaultView,
		focus: step ?? (failed && workflowTab !== "path" ? firstFailure : undefined),
		failure: review?.stopReason == null ? undefined : reviewStopReasonSentence(review.stopReason),
	};
}

function resultLimit(
	path: { workspaceSlug: string; reviewId: string },
	review: ReviewDetail | undefined,
	own: FollowedItemTrace | undefined,
	trace: ReviewTraceContent | null | undefined,
) {
	if (own || !review || !trace || trace.results.total <= trace.results.shown.length) {
		return;
	}
	return (
		<p>
			Showing {trace.results.shown.length} of {trace.results.total} results.{" "}
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/admin/practices/reviews/results"
						params={{ workspaceSlug: path.workspaceSlug }}
						search={{ reviewId: path.reviewId }}
					/>
				}
			>
				View all results
			</InlineLink>
		</p>
	);
}

function reviewTimeline(
	technicalReview: ReviewDetail | undefined,
	journal: ReturnType<typeof useReviewPageReads>["calls"],
	active: boolean,
	focus: string | undefined,
	onSelect: (step: string | undefined) => void,
) {
	const calls = visibleCalls(journal);
	return (
		technicalReview &&
		calls !== undefined &&
		calls.length > 0 && (
			<ReviewTimeline
				createdAt={technicalReview.createdAt}
				completedAt={technicalReview.completedAt}
				firstStartedAt={technicalReview.runtime?.firstStartedAt}
				active={active}
				workflows={
					journal?.status === "ready" && journal.data.contentState === "SHOWN"
						? journal.data.workflows
						: undefined
				}
				practiceNames={Object.fromEntries(
					technicalReview.practices.map((practice) => [
						practice.practiceSlug,
						practice.practiceName,
					]),
				)}
				calls={calls}
				selected={focus}
				onSelect={onSelect}
			/>
		)
	);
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
	const { results, unanswered, focus, defaultView, workflow, failure } = reviewOverview(
		own,
		technicalReview,
		trace,
		visibleCalls(reads.calls),
		step,
		result,
		search.workflowTab,
	);
	const { canRequest } = useReviewableWork();
	const actions = reviewActions(
		canRequest(item) ? item : undefined,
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
				workflow: active ? runningSummary(workflow, history) : undefined,
			}}
			failure={failure}
			trace={
				technicalReview && (
					<ReviewLineageRead
						workspaceSlug={workspaceSlug}
						review={technicalReview}
						results={results}
					/>
				)
			}
			resultLimit={resultLimit(path, technicalReview, own, trace)}
			unanswered={unanswered}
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
			timeline={reviewTimeline(technicalReview, reads.calls, active, focus, (id) => {
				void setSearch((previous) => ({
					...previous,
					view: "workflow",
					workflowTab: id === undefined ? "path" : "step",
					step: id,
				}));
			})}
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
					journal={reads.calls}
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
	if (state.status !== "ready" || !item || isActiveReview(state.reviewStatus)) {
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
			usage: visible && detail.audience !== "PERSONAL" ? (detail.usage ?? undefined) : undefined,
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
	const { calls: journal, trace } = reads;
	const content = trace?.status === "ready" ? trace.data.content : undefined;
	const calls = visibleCalls(journal);
	const { state: callState } = useSelectedReviewCall(path, calls, stepId);
	const patchSearch = useSearchPatch<{ step: string | undefined; workflowTab: "path" | "step" }>();
	const selectedCall = calls?.find((call) => call.id === stepId);
	const callList = calls !== undefined && (
		<ReviewCallList
			calls={selectedCall ? [selectedCall] : calls}
			names={{
				people: context?.people ?? {},
				practices: Object.fromEntries(
					review.practices.map(({ practiceSlug, practiceName }) => [practiceSlug, practiceName]),
				),
			}}
			detail={{
				selected: stepId,
				state: callState,
				onSelect: (step) =>
					patchSearch({ step, workflowTab: step === undefined ? "path" : "step" }),
			}}
		/>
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
				{journal?.status === "loading" && (
					<Skeleton className="h-16 w-full" aria-label="Loading workflow log" aria-busy="true" />
				)}
				{journal?.status === "error" && (
					<QueryErrorAlert {...journal} title="We could not load the workflow log" />
				)}
				{journal?.status === "ready" && journal.data.contentState !== "SHOWN" && (
					<p>{withheldContentWords(journal.data.contentState)}</p>
				)}
				{selectedCall && (
					<Button
						variant="link"
						size="inline"
						onClick={() => patchSearch({ step: undefined, workflowTab: "path" })}
					>
						All calls
					</Button>
				)}
				{!selectedCall && (calls?.length ?? 0) > 10 ? (
					<Collapsible>
						<CollapsibleSummary>Call details</CollapsibleSummary>
						<CollapsibleContent>{callList}</CollapsibleContent>
					</Collapsible>
				) : (
					callList
				)}
				{selectedCall?.contentState === "KEPT" &&
					callState.status === "ready" &&
					callState.call.contentState === "KEPT" && (
						<CallEvidenceLinks
							call={selectedCall.id}
							review={review}
							content={content}
							context={context}
						/>
					)}
				{trace?.status === "error" && problemStatusOf(trace.error) !== 404 && (
					<QueryErrorAlert {...trace} title="We could not load the results" />
				)}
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
		(result) => {
			if (result.evidenceHidden) {
				return [];
			}
			return result.places.flatMap((place) =>
				place.callId === call
					? [
							{
								resultId: result.id,
								id: evidencePlaceKey(place),
								label: `${place.path ?? placeLabel(place)} · ${result.practiceName}`,
							},
						]
					: [],
			);
		},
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
	journal: ReturnType<typeof useReviewPageReads>["calls"];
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
	journal,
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
			renderCall={(id) => {
				const origin = visibleCalls(journal)?.find(
					(call) => call.id === id && call.contentState === "KEPT",
				);
				if (!origin) {
					return null;
				}
				return (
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
						{origin.kind === "AGENT" ? "Agent call" : "Workflow call"}
					</InlineLink>
				);
			}}
			renderWorkflow={(practiceSlug) => {
				const step = visibleCalls(journal)?.find(
					(entry) => entry.practiceSlugs.includes(practiceSlug) && entry.contentState === "KEPT",
				);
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
						Open step in Timeline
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
	if (
		!own &&
		((earlier && earlier.results.total > earlier.results.shown.length) ||
			(trace && trace.results.total > trace.results.shown.length))
	) {
		return (
			<p>
				One review has more results than this page can show. Open each review to see all its
				results.
			</p>
		);
	}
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
			own={own !== undefined}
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
	return completed == null ? undefined : reviewDuration(completed.getTime() - created.getTime());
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
	const journal = useOwnReviewCalls(path, itemId, active);
	if (journal.status === "loading") {
		return <Skeleton className="h-16 w-full" aria-label="Loading workflow log" aria-busy="true" />;
	}
	if (journal.status === "error") {
		return <QueryErrorAlert {...journal} title="We could not load the workflow log" />;
	}
	if (journal.data.contentState !== "SHOWN") {
		return <p>{withheldContentWords(journal.data.contentState)}</p>;
	}
	if (journal.data.calls.length === 0) {
		return <p>No steps were recorded for the practices shown to you.</p>;
	}
	return <ReviewCallList calls={journal.data.calls} />;
}

function fileSummary(count: number | null) {
	return count === null ? undefined : `${count} ${count === 1 ? "file" : "files"}`;
}
