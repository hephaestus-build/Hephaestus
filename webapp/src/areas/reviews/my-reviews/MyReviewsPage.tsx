import { ClipboardList } from "lucide-react";
import type { ReactNode } from "react";
import type { FollowedItemTrace, MyReview, ReviewCalls as CallJournal } from "@/api/types.gen";
import {
	ReviewCalls,
	type ReviewCallsProps,
} from "@/areas/reviews/admin/practice-reviews/ReviewCalls";
import {
	feedbackSentence,
	feedbackSentenceAfterEarlyEnd,
} from "@/areas/reviews/vocabulary/withholding-defs";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	endedEarly,
	isActiveReview,
	OWN_REVIEW_STATUS_DEFS,
	REVIEW_PRACTICE_STATUS_DEFS,
	reviewReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Button } from "@/components/ui/button";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";

type Read<T> = PanelState<{ data: T }>;

interface Props {
	/** The way back to Work, for the header. */
	back: ReactNode;
	reviews: Read<{ content: MyReview[]; nextCursor?: string }>;
	selected: string | undefined;
	onSelect: (key: string | undefined) => void;
	onPage: (after: string | undefined) => void;
	earlierPage?: boolean;
	stale?: boolean;
	detail: Read<FollowedItemTrace>;
	/** The calls of the open review. */
	calls?: PanelState<{ journal: CallJournal }>;
	callDetail?: ReviewCallsProps["detail"];
	profile?: ReactNode;
	runs?: ReactNode;
}

function progress({
	detail,
	calls,
	callDetail,
	runs,
	profile,
}: Pick<Props, "detail" | "calls" | "callDetail" | "profile" | "runs">) {
	if (detail.status === "loading") {
		return <p role="status">Loading review…</p>;
	}
	if (detail.status === "error") {
		return (
			<QueryErrorAlert
				error={detail.error}
				title="This review is unavailable"
				pending={detail.pending}
				onRetry={detail.onRetry}
			/>
		);
	}
	const trace = detail.data;
	const { live, review } = trace;
	const running = isActiveReview(live.status);
	const results = running ? [] : trace.results;
	const feedback = review.feedbackAfterReview;
	const sentence = endedEarly(live.status) ? feedbackSentenceAfterEarlyEnd : feedbackSentence;
	const work = sentence(feedback, "work");
	const personal = sentence(feedback, "personal");
	const hasSentence = work !== undefined || personal !== undefined;
	const outcomes = new Set([feedback?.work, feedback?.personal]);
	const hasPlaceFailure = outcomes.has("NOT_WRITTEN");
	const hasWrittenFeedback = outcomes.has("FEEDBACK") || outcomes.has("PENDING");
	const failed = live.feedbackWriting === "FAILED";
	const feedbackContent = (
		<>
			{failed && !hasPlaceFailure && (
				<p>
					{hasWrittenFeedback
						? "Hephaestus could not write some feedback for this review."
						: "No feedback was written for this review."}
				</p>
			)}
			{hasSentence && (!failed || hasPlaceFailure || hasWrittenFeedback) && (
				<>
					<div>{work}</div>
					<div>{personal}</div>
				</>
			)}
		</>
	);
	const description =
		live.status === "RUNNING"
			? "The review is running."
			: definitionFor(OWN_REVIEW_STATUS_DEFS, live.status).description;
	const done = running ? "The review is still running." : "There is no observation to show.";
	return (
		<div className="space-y-3">
			<p role="status">{live.stopping ? "Hephaestus is stopping the review." : description}</p>
			<ul className="divide-y">
				{live.practices
					.filter((p) => !results.some((r) => r.practiceSlug === p.slug))
					.map((p) => {
						const def = definitionFor(REVIEW_PRACTICE_STATUS_DEFS, p.status);
						// Here the server also gives this reason for a missing consent, so the sentence names no cause.
						const reason =
							p.reason === "ROLE_UNAVAILABLE"
								? "It was not reviewed. This says nothing about the work."
								: reviewReasonSentence(p.reason ?? null);
						return (
							<li key={p.slug} className="space-y-1 py-3">
								<div className="flex flex-wrap items-center gap-2">
									<h3 className="font-medium">{p.name}</h3>
									<StatusBadge def={def} />
								</div>
								<div className="text-muted-foreground">
									{reason ?? (p.status === "DONE" ? done : def.description)}
								</div>
							</li>
						);
					})}
				{results.map((result) => (
					<li key={result.id} className="flex flex-wrap items-center gap-2 py-3">
						<h3 className="font-medium">{result.practiceName}</h3>
						<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
					</li>
				))}
			</ul>
			{!running && results.length === 0 && live.practices.length === 0 && (
				<p>There is no observation to show.</p>
			)}
			{!running && (failed || hasSentence) && (
				<Section level={3} size="sm" title="Feedback">
					{feedbackContent}
				</Section>
			)}
			{results.length > 0 && profile}
			{runs !== undefined && <div className="flex flex-wrap gap-3">{runs}</div>}
			{calls !== undefined && (
				<ReviewCalls
					state={calls}
					detail={callDetail}
					names={{
						people: {},
						practices: Object.fromEntries(live.practices.map(({ slug, name }) => [slug, name])),
					}}
				/>
			)}
		</div>
	);
}

export function MyReviewsPage({
	back,
	reviews,
	selected,
	onSelect,
	onPage,
	detail,
	calls,
	callDetail,
	runs,
	profile,
	earlierPage = false,
	stale = false,
}: Props) {
	const outside =
		selected !== undefined &&
		reviews.status === "ready" &&
		!reviews.data.content.some((row) => `${row.reviewId}/${row.itemId}` === selected);
	return (
		<PageLayout width="reading">
			<PageHeader
				back={back}
				title="My reviews"
				description="Open a review to see which practices Hephaestus checked and where your feedback went."
			/>
			{stale && <p role="status">Reviews are not updating. Showing the last update.</p>}
			{outside && (
				<Section
					title={
						detail.status === "ready" ? (
							<ItemReference to={detail.data.item.reference} level="placed" />
						) : (
							"Linked review"
						)
					}
				>
					{progress({ detail, calls, callDetail, profile, runs })}
					<Button variant="outline" onClick={() => onSelect(undefined)}>
						Close review
					</Button>
				</Section>
			)}
			{reviews.status === "loading" && <p role="status">Loading reviews…</p>}
			{reviews.status === "error" && (
				<QueryErrorAlert
					error={reviews.error}
					title="We could not load your reviews"
					pending={reviews.pending}
					onRetry={reviews.onRetry}
				/>
			)}
			{reviews.status === "ready" && (
				<>
					{!outside && reviews.data.content.length === 0 && (
						<EmptyState icon={<ClipboardList />} title="No reviews yet" headingLevel={2} />
					)}
					<ItemScope items={reviews.data.content.map((row) => row.reference)}>
						<Accordion
							value={selected === undefined ? [] : [selected]}
							onValueChange={(values) => onSelect(values[0])}
						>
							{reviews.data.content.map((row) => {
								const key = `${row.reviewId}/${row.itemId}`;
								const open = key === selected;
								const status =
									open && detail.status === "ready" ? detail.data.live.status : row.status;
								return (
									<AccordionItem key={key} value={key}>
										<AccordionTrigger headingLevel={2}>
											<span className="flex min-w-0 flex-1 items-center justify-between gap-2">
												<span className="grid min-w-0 flex-1 gap-1">
													<ItemReference to={row.reference} level="placed" interactive={false} />
													<time
														className="font-normal text-muted-foreground"
														dateTime={row.createdAt.toISOString()}
													>
														{formatDateTime(row.createdAt)}
													</time>
												</span>
												<StatusBadge def={definitionFor(OWN_REVIEW_STATUS_DEFS, status)} />
											</span>
										</AccordionTrigger>
										<AccordionContent>
											{open && progress({ detail, calls, callDetail, profile, runs })}
										</AccordionContent>
									</AccordionItem>
								);
							})}
						</Accordion>
					</ItemScope>
					{(earlierPage || reviews.data.nextCursor !== undefined) && (
						<nav aria-label="Review pages" className="flex justify-between gap-2">
							<Button variant="outline" disabled={!earlierPage} onClick={() => onPage(undefined)}>
								Newest reviews
							</Button>
							<Button
								variant="outline"
								disabled={reviews.data.nextCursor === undefined}
								onClick={() => onPage(reviews.data.nextCursor)}
							>
								Older reviews
							</Button>
						</nav>
					)}
				</>
			)}
		</PageLayout>
	);
}
