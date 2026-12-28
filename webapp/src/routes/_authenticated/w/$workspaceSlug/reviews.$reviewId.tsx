import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { z } from "zod";

import type { FollowedItemTrace, ItemRef, ReviewDetail, ReviewTraceContent } from "@/api/types.gen";
import { eventLabel } from "@/areas/practices/admin/practice-editor/review-events";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { shortVersion } from "@/areas/reviews/admin/practice-reviews/report/report-display";
import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";
import {
	practiceReviewsSearchSchema,
	feedbackLevel,
	reviewLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewActions } from "@/areas/reviews/admin/practice-reviews/ReviewActions";
import {
	ReviewHistory,
	ReviewTechnicalDetails,
} from "@/areas/reviews/admin/practice-reviews/ReviewLevel";
import { ReviewSteps } from "@/areas/reviews/admin/practice-reviews/ReviewSteps";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { ReviewResultRow } from "@/areas/reviews/profile/ReviewResultRow";
import {
	type OutcomeFilter,
	ReviewPage,
	type ReviewPageProps,
} from "@/areas/reviews/review-page/ReviewPage";
import { withheldContentWords } from "@/areas/reviews/vocabulary/review-content-state";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageBack } from "@/components/patterns/details/PageBack";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	REVIEW_STATUS_DEFS,
	isActiveReview,
} from "@/components/practice-vocabulary/review-status-defs";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { durationBetween, formatCalendarDate } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { isProblemType, problemStatusOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";

import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { RepositoryReviewReport } from "./-RepositoryReviewReport";
import {
	OwnResultRead,
	OwnReviewFeedback,
	TraceEntryRead,
	useReviewChanges,
	useOwnReviewSteps,
	StaffResultRead,
	useReviewPageReads,
} from "./-review-page-reads";
import { ReviewCaseEvidence } from "./-ReviewCaseEvidence";
import { ReviewLineageRead } from "./-ReviewLineageRead";
import { StaffReviewFeedback } from "./-StaffReviewFeedback";
import { PracticeReviewDrawer } from "./admin/practices/reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./admin/practices/reviews/-use-review-record-drawer";

const uuid = z.guid();
const reviewSearch = reportSearchSchema.extend({
	result: uuid.optional().catch(undefined),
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

function ReviewRoute() {
	const path = Route.useParams();
	const { workspaceSlug } = path;
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const { result } = search;
	const access = useWorkspaceAccess();
	const { member, staff, admin } = currentReviewReaders(access);
	const drawer = useReviewRecordDrawer();
	const reads = useReviewPageReads(path, member, admin, staff);
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => false });
	const own = member && reads.own.status === "ready" ? reads.own.data : undefined;
	const detail = admin && reads.admin.status === "ready" ? reads.admin.data : undefined;
	const visibleStaff = staff && detail?.contentState === "SHOWN" ? detail : undefined;
	const technicalReview = visibleStaff?.audience.kind === "PERSONAL" ? undefined : visibleStaff;
	const trace = reads.trace?.status === "ready" ? reads.trace.data.content : undefined;
	const needsPasskey =
		admin && reads.admin.status === "error" && isProblemType(reads.admin.error, "passkey-required");
	const item = own?.item ?? (detail?.contentState === "SHOWN" ? detail.item : undefined);
	const active = isActiveReview(own?.live.status ?? detail?.status ?? "COMPLETE");
	const back = (
		<PageBack
			parent={{
				path: `/w/${encodeURIComponent(workspaceSlug)}/${own !== undefined || !admin ? "work/reviews" : "reviews"}`,
				name: own !== undefined || !admin ? "Reviews of your work" : "All reviews",
			}}
		/>
	);
	const state = reviewPageState(reads, own, detail, admin, needsPasskey);
	const repeatable = item !== undefined && REVIEWABLE_ON_DEMAND.has(item.kind) && !active;
	const cancel = active && detail !== undefined ? <ReviewActions {...reads.cancel} /> : undefined;
	return (
		<ReviewPage
			state={state}
			view={search.view ?? "evidence"}
			onViewChange={(view) => {
				void setSearch((previous) => ({ ...previous, view }), { replace: true });
			}}
			outcome={search.outcome}
			renderOutcome={(outcome) => (
				<Link
					to="."
					search={(previous) => ({
						...previous,
						outcome: outcome === previous.outcome ? undefined : outcome,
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
			actions={
				repeatable ? (
					<Button
						variant="outline"
						pending={request.asking !== undefined}
						onClick={() => request.ask(item.id)}
					>
						{request.asking === undefined ? "Review again" : "Requesting review…"}
					</Button>
				) : (
					cancel
				)
			}
			practices={(outcome) => (
				<CasePractices
					workspaceSlug={workspaceSlug}
					outcome={outcome}
					selected={result}
					own={own}
					detail={detail}
					trace={trace ?? undefined}
					author={reads.author?.name}
				/>
			)}
			workflow={<CaseWorkflow path={path} own={own} review={technicalReview} reads={reads} />}
			feedback={<CaseFeedback path={path} own={own} trace={trace ?? undefined} />}
			changes={
				item && (
					<ReviewChanges
						path={path}
						item={item}
						own={own !== undefined}
						staff={technicalReview !== undefined}
					/>
				)
			}
			report={
				technicalReview?.kind === "SCAN" ? (
					<RepositoryReviewReport {...path} search={search} />
				) : undefined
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

function currentReviewReaders(access: ReturnType<typeof useWorkspaceAccess>) {
	const member = access.role !== undefined && access.error === undefined;
	return {
		member,
		staff: member && hasMinimumWorkspaceRole(access.role, "ADMIN"),
		admin: access.isAdmin && access.error === undefined,
	};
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
			outcomes: own.results.length === 0 ? undefined : ownOutcomeCounts(own.results),
		};
	}
	if (detail !== undefined) {
		const visible = detail.contentState === "SHOWN";
		const version = detail.reviewedVersion;
		return {
			status: "ready",
			item: detail.contentState === "SHOWN" ? detail.item : undefined,
			origin: detail.origin,
			createdAt: detail.createdAt,
			reviewStatus: detail.status,
			...(visible ? reviewVersion(detail.item, detail.itemVersion) : {}),
			reviewedVersion: visible ? staffVersion(detail, version) : undefined,
			elapsed: visible ? elapsed(detail.createdAt, detail.completedAt) : undefined,
			startedBy:
				visible && detail.startedBy !== null ? eventLabel(detail.startedBy.name, []) : undefined,
			files: fileSummary(reads.fileCount),
			outcomes:
				visible && detail.audience.kind !== "PERSONAL" ? (detail.results ?? undefined) : undefined,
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
}: {
	path: { workspaceSlug: string; reviewId: string };
	review: ReviewDetail;
	reads: ReturnType<typeof useReviewPageReads>;
}) {
	const { steps, trace } = reads;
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
				<ReviewLineageRead workspaceSlug={path.workspaceSlug} review={review} />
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
								renderDetail={(step) => <TraceEntryRead path={{ ...path, stepId: step.id }} />}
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

function OwnPractices({
	workspaceSlug,
	item,
	selected,
	outcome,
}: {
	workspaceSlug: string;
	item: FollowedItemTrace;
	selected: string | undefined;
	outcome: OutcomeFilter | undefined;
}) {
	const results = item.results
		.filter((result) => outcome === undefined || result.outcome === outcome)
		.sort((a, b) => Number(b.outcome === "NOT_MET") - Number(a.outcome === "NOT_MET"));
	const unreported =
		outcome === undefined
			? item.live.practices.filter(
					(practice) => !results.some((result) => result.practiceSlug === practice.slug),
				)
			: [];
	if (results.length === 0 && unreported.length === 0) {
		return <p className="text-sm text-muted-foreground">There are no results to show.</p>;
	}
	return (
		<ItemGroup render={<ul />} variant="outline">
			{results.map((result) => (
				<li
					key={result.id}
					id={`result-${result.id}`}
					data-highlighted={result.id === selected ? "" : undefined}
					className="data-highlighted:bg-muted/50"
				>
					<ReviewResultRow
						key={`${result.id}:${String(result.id === selected)}`}
						result={result}
						defaultOpen={result.id === selected}
						details={
							<OwnResultRead
								workspaceSlug={workspaceSlug}
								resultId={result.id}
								itemId={item.item.id}
							/>
						}
					/>
				</li>
			))}
			{unreported.map((practice) => (
				<ReviewPracticeRow
					key={practice.slug}
					name={practice.name}
					state={{ status: practice.status }}
				/>
			))}
		</ItemGroup>
	);
}

interface CasePracticesProps {
	workspaceSlug: string;
	own: FollowedItemTrace | undefined;
	detail: ReviewDetail | undefined;
	trace: ReviewTraceContent | undefined;
	selected: string | undefined;
	outcome: OutcomeFilter | undefined;
	author: string | undefined;
}

function CasePractices({
	workspaceSlug,
	own,
	detail,
	trace,
	selected,
	outcome,
	author,
}: CasePracticesProps) {
	if (own !== undefined) {
		return (
			<OwnPractices
				workspaceSlug={workspaceSlug}
				item={own}
				selected={selected}
				outcome={outcome}
			/>
		);
	}
	if (detail === undefined) {
		return <p>Evidence is unavailable.</p>;
	}
	if (detail.audience.kind === "PERSONAL") {
		return <p>Only {author ?? "the person"} can read the results.</p>;
	}
	const withheld = withheldContentWords(detail.contentState);
	if (withheld !== undefined) {
		return <p>{withheld}</p>;
	}
	return (
		<ReviewCaseEvidence
			key={`${selected ?? ""}:${outcome ?? ""}`}
			practices={detail.practices}
			results={trace?.results.shown ?? []}
			total={trace?.results.total}
			outcome={outcome}
			selected={selected}
			renderEvidence={(result, place) => (
				<StaffResultRead workspaceSlug={workspaceSlug} resultId={result.id} place={place} />
			)}
			renderFeedback={(result) =>
				trace?.feedback.onWork
					.filter((piece) => piece.resultIds.includes(result.id))
					.map((piece) => (
						<InlineLink
							key={piece.id}
							render={<DetailStackLink entry={feedbackLevel(piece.id)} single />}
						>
							Feedback on the work
						</InlineLink>
					))
			}
		/>
	);
}

function CaseFeedback({
	path,
	own,
	trace,
}: {
	path: { workspaceSlug: string; reviewId: string };
	own: FollowedItemTrace | undefined;
	trace: ReviewTraceContent | undefined;
}) {
	if (own !== undefined) {
		return (
			<div className="space-y-3">
				<OwnReviewFeedback review={own.review} />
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
	return <StaffReviewFeedback {...path} trace={trace} />;
}

function ReviewChanges({
	path,
	item,
	own,
	staff,
}: {
	path: { workspaceSlug: string; reviewId: string };
	item: ItemRef;
	own: boolean;
	staff: boolean;
}) {
	const reads = useReviewChanges(path, item.id, own, staff);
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
		<div className="space-y-3">
			{work}
			<ItemGroup render={<ul />} variant="outline">
				{reads.reviews.map(({ review, results }) => (
					<li key={review.id} className="flex flex-wrap items-center gap-x-3 gap-y-1 px-4 py-2">
						{review.id === path.reviewId ? (
							<span>This review</span>
						) : (
							<InlineLink
								render={
									<Link
										to="/w/$workspaceSlug/reviews/$reviewId"
										params={{ workspaceSlug: path.workspaceSlug, reviewId: review.id }}
									/>
								}
							>
								{formatCalendarDate(review.createdAt)}
							</InlineLink>
						)}
						<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, review.status)} />
						{review.itemVersion !== undefined && (
							<span>Version {shortVersion(review.itemVersion)}</span>
						)}
						{results !== undefined && results.length > 0 && (
							<span>
								{ownOutcomeCounts(results).met} met · {ownOutcomeCounts(results).notMet} not met
							</span>
						)}
					</li>
				))}
			</ItemGroup>
		</div>
	);
}

function ownOutcomeCounts(results: FollowedItemTrace["results"]) {
	return {
		met: results.filter(({ outcome }) => outcome === "MET").length,
		notMet: results.filter(({ outcome }) => outcome === "NOT_MET").length,
		couldNotDetermine: results.filter(({ outcome }) => outcome === "COULD_NOT_DETERMINE").length,
		doesNotApply: results.filter(({ outcome }) => outcome === "DOES_NOT_APPLY").length,
	};
}

function reviewVersion(item: ItemRef, version: string | undefined | null) {
	return {
		source: item.container,
		reviewedVersion: version == null ? undefined : shortVersion(version),
	};
}

function elapsed(created: Date, completed: Date | null | undefined) {
	return completed == null ? undefined : durationBetween(created, completed);
}

function staffVersion(review: ReviewDetail, version: ReviewDetail["reviewedVersion"]) {
	if (version != null && "commit" in version) {
		return [version.ref, shortVersion(version.commit)].filter(Boolean).join(" · ");
	}
	return reviewVersion(review.item, review.itemVersion).reviewedVersion;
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
}: {
	path: { workspaceSlug: string; reviewId: string };
	own: FollowedItemTrace | undefined;
	review: ReviewDetail | undefined;
	reads: ReturnType<typeof useReviewPageReads>;
}) {
	if (review !== undefined) {
		return <AdminTrace path={path} review={review} reads={reads} />;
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
