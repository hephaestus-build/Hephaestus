import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { z } from "zod";
import { eventLabel } from "@/areas/practices/admin/practice-editor/review-events";
import { SheetHistory } from "@/areas/reviews/admin/practice-reviews/RecordSheet";
import { recordLevel, traceLevel } from "@/areas/reviews/admin/practice-reviews/review-layers";
import { practiceReviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { itemEvent } from "@/areas/reviews/admin/practice-reviews/WorkLevel";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { reviewedWorkVersion } from "@/lib/item-kinds";
import { PracticeReviewDrawer } from "./admin/practices/reviews/-PracticeReviewDrawer";
import { useReviewRecordDrawer } from "./admin/practices/reviews/-use-review-record-drawer";

import {
	getItemTraceOptions,
	getMyReviewOptions,
	getWorkPageOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	WorkPage as WorkData,
	FollowedItemTrace,
	ItemRef,
	ItemTrace,
	ProfileReview,
	ReviewRef,
} from "@/api/types.gen";
import { REVIEWABLE_ON_DEMAND } from "@/areas/reviews/admin/practice-reviews/job-utils";
import { reviewRefetchInterval } from "@/areas/reviews/hooks/review-refetch-interval";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { TraceRefusalAlert } from "@/areas/reviews/practice-trace/TraceRefusalAlert";
import { WorkReviewComparison } from "@/areas/reviews/review-page/WorkReviewComparison";
import { personLevel } from "@/areas/work/activity/activity-search";
import { WorkPage, type WorkPageProps } from "@/areas/work/activity/WorkPage";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	countReviewOutcomes,
	outcomeSlots,
} from "@/components/practice-vocabulary/review-outcome-counts";
import {
	isActiveReview,
	REVIEW_STATUS_DEFS,
} from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { useNow } from "@/hooks/use-now";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { formatDayTime, timeAgo } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { isProblemType } from "@/lib/problem-detail";
import { useSearchPatch } from "@/lib/search-params";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useWorkFeedback, WorkFeedback } from "./-WorkFeedback";

import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";

const itemIdPattern = /^[1-9]\d{0,18}$/u;
const searchSchema = z.object({
	detail: practiceReviewsSearchSchema.shape.detail,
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
	const member = access.role !== undefined && access.error === undefined;
	const staff = member && hasMinimumWorkspaceRole(access.role, "ADMIN");
	const { own, primary, staffRead, history } = useWorkPageReads(path, page, staff);
	const ownReviews = primary?.reviews.content ?? [];
	const feedback = useWorkFeedback(workspaceSlug, itemId, primary !== undefined && member);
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
			metadata={
				primary && (
					<WorkMetadata
						workspaceSlug={workspaceSlug}
						page={primary}
						latest={refs.find(({ completedAt }) => completedAt != null)}
						staff={staff}
					/>
				)
			}
			feedback={
				item !== undefined && showsWorkFeedback(feedback, ownReviews.length > 0) ? (
					<WorkFeedback workspaceSlug={workspaceSlug} selected={selected} data={feedback} />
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
						<WorkReviewComparison workspaceSlug={workspaceSlug} reviews={ownReviews} />
						{refs.length > 0 ? (
							<WorkReviews workspaceSlug={workspaceSlug} reviews={refs} own={ownReviews} />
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
			history={
				<WorkHistory
					workspaceSlug={workspaceSlug}
					itemId={itemId}
					events={history?.events}
					needsPasskey={needsPasskey}
				/>
			}
		/>
	);
}

function useWorkPageReads(
	path: { workspaceSlug: string; itemId: string },
	page: number,
	staff: boolean,
) {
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
	return { own, primary, staffRead, history };
}

function canRequestReview(item: ItemRef | undefined, readable: boolean) {
	return (
		readable &&
		item !== undefined &&
		item.removedAt === undefined &&
		REVIEWABLE_ON_DEMAND.has(item.kind)
	);
}

function showsWorkFeedback(feedback: ReturnType<typeof useWorkFeedback>, hasOwnReviews: boolean) {
	return (
		(hasOwnReviews && feedback.state.status !== "ready") ||
		feedback.cards.length > 0 ||
		feedback.copyOnlyCards.length > 0
	);
}

function WorkHistory({
	workspaceSlug,
	itemId,
	events,
	needsPasskey,
}: {
	workspaceSlug: string;
	itemId: string;
	events?: ItemTrace["events"];
	needsPasskey: boolean;
}) {
	const drawer = useReviewRecordDrawer();
	if (needsPasskey) {
		return (
			<Section title="Admin tools">
				<InlineAdminPasskey />
			</Section>
		);
	}
	if (events === undefined) {
		return null;
	}
	const work = { kind: "item", id: itemId } as const;
	return (
		<>
			<Section title="Work history">
				<div className="flex flex-wrap gap-2">
					<Button
						variant="outline"
						size="sm"
						render={<DetailStackLink entry={traceLevel(work)} single />}
					>
						Evidence and delivery
					</Button>
					<Button
						variant="outline"
						size="sm"
						render={<DetailStackLink entry={recordLevel(work)} single />}
					>
						Work record
					</Button>
				</div>
				{events.length > 0 ? (
					<SheetHistory
						events={events.map((event) =>
							itemEvent(event, (name) => eventLabel(name, []), workspaceSlug),
						)}
					/>
				) : (
					<p>No events recorded yet.</p>
				)}
			</Section>
			<PracticeReviewDrawer workspaceSlug={workspaceSlug} {...drawer} />
		</>
	);
}

function reviewActionLabel(reviews: number, pending: boolean) {
	if (pending) {
		return "Requesting review…";
	}
	return reviews === 0 ? "Review work" : "Review again";
}

function WorkReviews({
	workspaceSlug,
	reviews,
	own,
}: {
	workspaceSlug: string;
	reviews: ReviewRef[];
	own: ProfileReview[];
}) {
	const now = useNow();
	return (
		<ItemGroup render={<ul />} variant="outline">
			{reviews.map((review) => {
				const profile = own.find((entry) => entry.review.id === review.id);
				return (
					<li key={review.id}>
						<Item variant="row">
							<ItemContent>
								<ItemTitle>
									<InlineLink
										render={
											<Link
												to="/w/$workspaceSlug/reviews/$reviewId"
												params={{ workspaceSlug, reviewId: review.id }}
												search={{ mine: profile === undefined ? undefined : true }}
											/>
										}
									>
										<time
											dateTime={review.createdAt.toISOString()}
											title={formatDayTime(review.createdAt, new Date(now))}
										>
											{timeAgo(review.createdAt, now)}
										</time>
									</InlineLink>
								</ItemTitle>
								<ItemDescription>{reviewSummary(review, profile)}</ItemDescription>
							</ItemContent>
							<ItemActions>
								<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, review.status)} />
							</ItemActions>
						</Item>
						{profile !== undefined && profile.results.length > 0 && (
							<div className="px-4 pb-3">
								<OutcomeStrip
									label="Results by outcome"
									slots={outcomeSlots(countReviewOutcomes(profile.results), (outcome) => (
										<Link
											to="/w/$workspaceSlug/reviews/$reviewId"
											params={{ workspaceSlug, reviewId: review.id }}
											search={{ outcome, mine: true }}
										/>
									))}
								/>
							</div>
						)}
					</li>
				);
			})}
		</ItemGroup>
	);
}

function reviewSummary(review: ReviewRef, own: ProfileReview | undefined) {
	const results = own?.results ?? [];
	const version = reviewedWorkVersion(review.item, review.itemVersion);
	const problems = results.reduce((count, result) => count + result.problems.length, 0);
	const sent = own?.feedback.filter(({ state }) => state === "DELIVERED").length ?? 0;
	return [
		definitionFor(REVIEW_ORIGIN_DEFS, review.origin).label,
		problems > 0 ? `${problems} ${problems === 1 ? "problem" : "problems"}` : undefined,
		sent > 0 ? `${sent} feedback delivered` : undefined,
		version === undefined ? undefined : `Version ${version}`,
	]
		.filter(Boolean)
		.join(" · ");
}

function WorkMetadata({
	workspaceSlug,
	page,
	latest,
	staff,
}: {
	workspaceSlug: string;
	page: WorkData;
	latest: ReviewRef | undefined;
	staff: boolean;
}) {
	const now = useNow();
	const { author } = page;
	const reviewed = latest?.completedAt;
	const privateToSomeoneElse =
		staff && author?.name !== undefined && page.reviews.totalElements === 0;
	return (
		<>
			<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
				{author?.login !== undefined && author.name !== undefined && (
					<PeopleLink
						subject={{ kind: "person", name: author.name, avatarUrl: author.avatarUrl }}
						render={
							<Link
								to="/w/$workspaceSlug/work"
								params={{ workspaceSlug }}
								search={{ view: "workspace", ...detailSearch(personLevel(author.login)) }}
							/>
						}
					/>
				)}
				{page.state === "OPEN" && <span>Open</span>}
				{page.state === "CLOSED" && <span>Closed</span>}
				{page.state === "MERGED" && <span>Merged</span>}
				{reviewed != null && (
					<time dateTime={reviewed.toISOString()} title={formatDayTime(reviewed, new Date(now))}>
						Last reviewed {timeAgo(reviewed, now)}
					</time>
				)}
			</div>
			{privateToSomeoneElse && <p>Only {author.name} can read their feedback.</p>}
		</>
	);
}
