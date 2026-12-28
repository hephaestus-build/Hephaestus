import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { z } from "zod";

import {
	getItemTraceOptions,
	getMyReviewOptions,
	getWorkPageOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	FollowedItemTrace,
	ItemRef,
	ItemTrace,
	ProfileReview,
	ReviewRef,
} from "@/api/types.gen";
import { OwnFeedbackList } from "@/areas/mentor/feedback/OwnFeedbackList";
import { useFeedbackResponseWrite } from "@/areas/mentor/hooks/use-feedback-response-write";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { WorkPage, type WorkPageProps } from "@/areas/work/activity/WorkPage";
import { PageBack } from "@/components/patterns/details/PageBack";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { ITEM_EVENT_STATE_DEFS } from "@/components/practice-vocabulary/item-event-defs";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";
import {
	isActiveReview,
	REVIEW_STATUS_DEFS,
} from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { formatDateTime } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { isProblemType } from "@/lib/problem-detail";
import { useSearchPatch } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";

const itemIdPattern = /^[1-9]\d{0,18}$/u;
const searchSchema = z.object({
	feedback: z.guid().optional().catch(undefined),
	page: z.number().int().min(0).optional().catch(undefined),
});

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/work_/$itemId")({
	validateSearch: searchSchema,
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: false } },
	beforeLoad: ({ params }) => {
		if (!itemIdPattern.test(params.itemId) || BigInt(params.itemId) > 9_223_372_036_854_775_807n) {
			throw notFound();
		}
	},
	head: pageHead("Work"),
	remountDeps: ({ params }) => params,
	component: WorkRoute,
});

function WorkRoute() {
	const path = Route.useParams();
	const { workspaceSlug, itemId } = path;
	const { feedback: selected, page = 0 } = Route.useSearch();
	const patch = useSearchPatch<z.infer<typeof searchSchema>>();
	const access = useWorkspaceAccess();
	const staff = access.error === undefined && hasMinimumWorkspaceRole(access.role, "ADMIN");
	const ownOptions = getWorkPageOptions({ path, query: { page } });
	const own = useQuery({ ...ownOptions, gcTime: 0 });
	const staffOptions = getItemTraceOptions({ path, ...inlinePasskey });
	const staffRead = useQuery({
		...staffOptions,
		enabled: staff,
		gcTime: 0,
		refetchInterval: reviewRefetchInterval((data: ItemTrace) =>
			data.reviews.some(({ status }) => isActiveReview(status)),
		),
	});
	useQueryReadRefusal(ownOptions.queryKey, own.isError, own.error);
	useQueryReadRefusal(staffOptions.queryKey, staffRead.isError, staffRead.error);
	const history = staff && staffRead.isSuccess ? staffRead.data : undefined;
	const primary = own.isSuccess ? own.data : undefined;
	const ownReviews = primary?.reviews.content ?? [];
	const refs = [
		...new Map(
			[...(history?.reviews ?? []), ...ownReviews.map(({ review }) => review)].map((review) => [
				review.id,
				review,
			]),
		).values(),
	].sort((a, b) => b.createdAt.getTime() - a.createdAt.getTime());
	const request = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const requestedOptions = getMyReviewOptions({
		path: { workspaceSlug, reviewId: request.accepted?.reviewId ?? "" },
	});
	const requested = useQuery({
		...requestedOptions,
		enabled: request.accepted !== undefined,
		gcTime: 0,
		refetchInterval: reviewRefetchInterval((data: FollowedItemTrace) =>
			isActiveReview(data.live.status),
		),
	});
	useQueryReadRefusal(requestedOptions.queryKey, requested.isError, requested.error);
	const item = primary?.item ?? history?.item;
	const canRequest = canRequestReview(item, staff || ownReviews.length > 0);
	const active = refs.find(({ status }) => isActiveReview(status));
	const mayBeRunning =
		request.accepted !== undefined &&
		(requested.isPending || (requested.isSuccess && isActiveReview(requested.data.live.status)));
	const needsPasskey =
		staff && staffRead.isError && isProblemType(staffRead.error, "passkey-required");
	const state: WorkPageProps["state"] =
		item === undefined
			? panelState(own, () => ({ status: "loading" as const }))
			: { status: "ready", item };
	return (
		<WorkPage
			state={state}
			back={
				<PageBack parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/work`, name: "Work" }} />
			}
			action={
				canRequest && active === undefined && !mayBeRunning ? (
					<Button
						variant="outline"
						pending={request.asking !== undefined}
						onClick={() => request.ask(itemId)}
					>
						{reviewActionLabel(refs.length, request.asking !== undefined)}
					</Button>
				) : undefined
			}
			feedback={
				ownReviews.some(({ feedback }) => exposedFeedback(feedback).length > 0) ? (
					<WorkFeedback workspaceSlug={workspaceSlug} reviews={ownReviews} selected={selected} />
				) : undefined
			}
			reviews={
				refs.length > 0 ||
				history !== undefined ||
				request.accepted !== undefined ||
				request.refusal !== undefined ? (
					<div className="space-y-3">
						{request.refusal && <TraceRefusalAlert refusal={request.refusal.outcome} />}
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
						{refs.length > 0 ? (
							<WorkReviews workspaceSlug={workspaceSlug} reviews={refs} />
						) : (
							<p>No reviews yet.</p>
						)}
						{page > 0 && (
							<Button
								variant="outline"
								onClick={() => patch({ page: page === 1 ? undefined : page - 1 })}
							>
								Newer reviews
							</Button>
						)}
						{page + 1 < (primary?.reviews.totalPages ?? 0) && (
							<Button variant="outline" onClick={() => patch({ page: page + 1 })}>
								Earlier reviews
							</Button>
						)}
					</div>
				) : undefined
			}
			history={<WorkHistory events={history?.events} needsPasskey={needsPasskey} />}
		/>
	);
}

function canRequestReview(item: ItemRef | undefined, readable: boolean) {
	return (
		readable &&
		item !== undefined &&
		item.removedAt === undefined &&
		REVIEWABLE_ON_DEMAND.has(item.kind)
	);
}

function WorkHistory({
	events,
	needsPasskey,
}: {
	events?: ItemTrace["events"];
	needsPasskey: boolean;
}) {
	if (needsPasskey) {
		return (
			<Section title="Admin tools">
				<InlineAdminPasskey />
			</Section>
		);
	}
	if (events === undefined || events.length === 0) {
		return null;
	}
	return (
		<Section title="Work history">
			<ol className="divide-y border-y text-sm">
				{events.map((event) => (
					<li key={event.id} className="flex flex-wrap justify-between gap-2 py-2">
						<span>{definitionFor(ITEM_EVENT_STATE_DEFS, event.state).label}</span>
						<time dateTime={event.occurredAt.toISOString()}>
							{formatDateTime(event.occurredAt)}
						</time>
					</li>
				))}
			</ol>
		</Section>
	);
}

function reviewActionLabel(reviews: number, pending: boolean) {
	if (pending) {
		return "Requesting review…";
	}
	return reviews === 0 ? "Review work" : "Review again";
}

function WorkReviews({ workspaceSlug, reviews }: { workspaceSlug: string; reviews: ReviewRef[] }) {
	return (
		<ItemGroup render={<ul />} variant="outline">
			{reviews.map((review) => (
				<li key={review.id}>
					<Item variant="row">
						<ItemContent>
							<ItemTitle>
								<InlineLink
									render={
										<Link
											to="/w/$workspaceSlug/reviews/$reviewId"
											params={{ workspaceSlug, reviewId: review.id }}
										/>
									}
								>
									<time dateTime={review.createdAt.toISOString()}>
										{formatDateTime(review.createdAt)}
									</time>
								</InlineLink>
							</ItemTitle>
						</ItemContent>
						<ItemActions>
							<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, review.status)} />
						</ItemActions>
					</Item>
				</li>
			))}
		</ItemGroup>
	);
}

function WorkFeedback({
	workspaceSlug,
	reviews,
	selected,
}: {
	workspaceSlug: string;
	reviews: ProfileReview[];
	selected: string | undefined;
}) {
	const responses = useFeedbackResponseWrite(workspaceSlug);
	const feedback = [
		...new Map(
			exposedFeedback(reviews.flatMap((review) => review.feedback)).map((piece) => [
				piece.id,
				piece,
			]),
		).values(),
	];
	const selectedPiece = feedback.find((piece) => piece.id === selected);
	const relevantResults = reviews.flatMap(({ results, review }) =>
		results.filter((result) => result.outcome === "NOT_MET").map((result) => ({ result, review })),
	);
	return (
		<div className="space-y-4">
			{relevantResults.length > 0 && (
				<ul className="divide-y border-y">
					{relevantResults.map(({ result, review }) => (
						<li className="space-y-1 py-2 text-sm" key={`${review.id}/${result.id}`}>
							<p>{result.summary ?? result.practiceName}</p>
							<InlineLink
								render={
									<Link
										to="/w/$workspaceSlug/reviews/$reviewId"
										params={{ workspaceSlug, reviewId: review.id }}
										search={{ result: result.id }}
										hash={`result-${result.id}`}
									/>
								}
							>
								{result.practiceName}
							</InlineLink>
						</li>
					))}
				</ul>
			)}
			<OwnFeedbackList
				feedback={
					selectedPiece === undefined
						? feedback
						: [selectedPiece, ...feedback.filter((piece) => piece.id !== selectedPiece.id)]
				}
				responses={responses}
			/>
		</div>
	);
}
