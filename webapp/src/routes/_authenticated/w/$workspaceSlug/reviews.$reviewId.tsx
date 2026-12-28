import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { z } from "zod";

import type { FollowedItemTrace, ReviewDetail, ReviewTraceContent } from "@/api/types.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { reportSearchSchema } from "@/areas/reviews/admin/practice-reviews/report/report-search";
import {
	practiceReviewsSearchSchema,
	resultLevel,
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
import { ReviewPage, type ReviewPageProps } from "@/areas/reviews/review-page/ReviewPage";
import { withheldContentWords } from "@/areas/reviews/vocabulary/review-content-state";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageBack } from "@/components/patterns/details/PageBack";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";
import { isProblemType, problemStatusOf } from "@/lib/problem-detail";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";

import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { RepositoryReviewReport } from "./-RepositoryReviewReport";
import {
	OwnResultRead,
	OwnReviewFeedback,
	ReviewTraceRead,
	StaffResultRead,
	useReviewPageReads,
} from "./-review-page-reads";
import { ReviewLineageRead } from "./-ReviewLineageRead";
import { PracticeReviewDrawer } from "./admin/practices/reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./admin/practices/reviews/-use-review-record-drawer";

const uuid = z.guid();
const reviewSearch = reportSearchSchema.extend({
	result: uuid.optional().catch(undefined),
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
	const { result } = search;
	const access = useWorkspaceAccess();
	const member = access.role !== undefined && access.error === undefined;
	const staff = member && hasMinimumWorkspaceRole(access.role, "ADMIN");
	const admin = access.isAdmin && access.error === undefined;
	const drawer = useReviewRecordDrawer();
	const reads = useReviewPageReads(path, member, admin, staff);
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => false });
	const own = member && reads.own.status === "ready" ? reads.own.data : undefined;
	const detail = admin && reads.admin.status === "ready" ? reads.admin.data : undefined;
	const technicalReview = staff && detail?.contentState === "SHOWN" ? detail : undefined;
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
	const state = reviewPageState(workspaceSlug, result, reads, own, detail, admin, needsPasskey);
	const repeatable = item !== undefined && REVIEWABLE_ON_DEMAND.has(item.kind) && !active;
	const cancel = active && detail !== undefined ? <ReviewActions {...reads.cancel} /> : undefined;
	return (
		<ReviewPage
			state={state}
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
			admin={
				<>
					{needsPasskey && (
						<Section title="Admin tools">
							<InlineAdminPasskey />
						</Section>
					)}
					{technicalReview !== undefined && technicalReview.audience.kind !== "PERSONAL" && (
						<AdminTrace path={path} review={technicalReview} reads={reads} />
					)}
					{technicalReview?.kind === "SCAN" && <RepositoryReviewReport {...path} search={search} />}
					{detail !== undefined && staff && (
						<PracticeReviewDrawer workspaceSlug={workspaceSlug} {...drawer} />
					)}
					{request.accepted && (
						<ReviewRequestedNotice
							review={
								<Link
									to="/w/$workspaceSlug/reviews/$reviewId"
									params={{ workspaceSlug, reviewId: request.accepted.reviewId }}
								/>
							}
						/>
					)}
				</>
			}
		/>
	);
}

function reviewPageState(
	workspaceSlug: string,
	result: string | undefined,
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
			practices: <OwnPractices workspaceSlug={workspaceSlug} item={own} selected={result} />,
			feedback:
				own.review.feedbackAfterReview == null ? undefined : (
					<OwnReviewFeedback review={own.review} />
				),
		};
	}
	if (detail !== undefined) {
		const trace = reads.trace?.status === "ready" ? reads.trace.data.content : undefined;
		return {
			status: "ready",
			item: detail.contentState === "SHOWN" ? detail.item : undefined,
			origin: detail.origin,
			createdAt: detail.createdAt,
			reviewStatus: detail.status,
			practices: (
				<StaffPractices
					workspaceSlug={workspaceSlug}
					review={detail}
					trace={trace ?? undefined}
					selected={result}
					author={reads.author?.name}
				/>
			),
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
				title="Timeline"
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
				<ReviewHistory review={review} trace={trace?.status === "ready" ? trace.data : undefined} />
			</Section>
			{steps?.status === "loading" && (
				<Skeleton aria-busy="true" aria-label="Loading review trace" className="h-28 w-full" />
			)}
			{steps?.status === "ready" && steps.data.contentState === "SHOWN" && (
				<>
					<ReviewTraceRead path={path} review={review} steps={steps.data.steps} />
					<ReviewSteps
						state={{ status: "ready", steps: steps.data.steps }}
						foldKey="review.page.workflow-log"
					/>
				</>
			)}
			{steps?.status === "ready" && steps.data.contentState !== "SHOWN" && (
				<Section title="Review trace">
					<p>{withheldContentWords(steps.data.contentState)}</p>
				</Section>
			)}
			<ReviewLineageRead workspaceSlug={path.workspaceSlug} review={review} />
			<ReviewTechnicalDetails workspaceSlug={path.workspaceSlug} review={review} />
			{reads.trace?.status === "error" && problemStatusOf(reads.trace.error) !== 404 && (
				<QueryErrorAlert {...reads.trace} title="We could not load the results" />
			)}
			{reads.steps?.status === "error" && problemStatusOf(reads.steps.error) !== 404 && (
				<QueryErrorAlert {...reads.steps} title="We could not load the review trace" />
			)}
		</>
	);
}

function OwnPractices({
	workspaceSlug,
	item,
	selected,
}: {
	workspaceSlug: string;
	item: FollowedItemTrace;
	selected: string | undefined;
}) {
	const results = [...item.results].sort(
		(a, b) => Number(b.outcome === "NOT_MET") - Number(a.outcome === "NOT_MET"),
	);
	const unreported = item.live.practices.filter(
		(practice) => !results.some((result) => result.practiceSlug === practice.slug),
	);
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

function StaffPractices({
	workspaceSlug,
	review,
	trace,
	selected,
	author,
}: {
	workspaceSlug: string;
	review: ReviewDetail;
	trace?: ReviewTraceContent;
	selected: string | undefined;
	author?: string;
}) {
	const personal = review.audience.kind === "PERSONAL";
	const withheld = personal
		? `Only ${author ?? "the person"} can read the results.`
		: withheldContentWords(review.contentState);
	if (withheld !== undefined && review.practices.length === 0) {
		return <p className="text-sm text-muted-foreground">{withheld}</p>;
	}
	return (
		<div className="space-y-3">
			{withheld !== undefined && <p className="text-sm text-muted-foreground">{withheld}</p>}
			<ItemGroup render={<ul />} variant="outline">
				{review.practices.map((practice) => {
					const results =
						trace?.results.shown.filter(
							(result) => result.practiceSlug === practice.practiceSlug,
						) ?? [];
					const only = results.length === 1 ? results[0] : undefined;
					return (
						<ReviewPracticeRow
							key={practice.practiceSlug}
							name={practice.practiceName}
							version={practice.number}
							state={only === undefined ? { status: practice.status } : { outcome: only.outcome }}
						>
							{results.map((result) => (
								<div className="px-4 pb-3 text-sm" key={result.id} id={`result-${result.id}`}>
									{result.summary !== null && <p className="wrap-anywhere">{result.summary}</p>}
									<InlineLink render={<DetailStackLink entry={resultLevel(result.id)} single />}>
										Open result record
									</InlineLink>
									{!result.evidenceHidden && (
										<Collapsible
											key={String(result.id === selected)}
											defaultOpen={result.id === selected}
										>
											<CollapsibleSummary>Evidence for {result.item.label}</CollapsibleSummary>
											<CollapsibleContent>
												<StaffResultRead workspaceSlug={workspaceSlug} resultId={result.id} />
											</CollapsibleContent>
										</Collapsible>
									)}
									{trace?.feedback.onWork
										.filter((piece) => piece.resultIds.includes(result.id))
										.flatMap((piece) => piece.comments)
										.flatMap((copy) =>
											copy.url === null
												? []
												: [
														<p key={copy.url}>
															<InlineLink href={copy.url} external>
																Read posted feedback
															</InlineLink>
														</p>,
													],
										)}
								</div>
							))}
						</ReviewPracticeRow>
					);
				})}
			</ItemGroup>
		</div>
	);
}
