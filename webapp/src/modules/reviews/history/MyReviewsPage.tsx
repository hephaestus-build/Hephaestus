import { ClipboardList } from "lucide-react";
import type { ReactNode } from "react";
import type { FollowedItemTrace, MyReview } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Button } from "@/components/ui/button";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import {
	endedEarly,
	isActiveReview,
	OWN_REVIEW_STATUS_DEFS,
	reviewPracticeStatusDef,
	reviewReasonSentence,
} from "@/domain/reviews/review-status-defs";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import {
	feedbackSentence,
	feedbackSentenceAfterEarlyEnd,
} from "@/modules/reviews/runs/shared/feedback-after-review";
import { ReviewWorkflows } from "@/modules/reviews/workflows/ReviewWorkflows";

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
	/** The way to the page of the open review, which has its answers with their evidence. */
	reviewLink?: ReactNode;
	runs?: ReactNode;
}

function progress({ detail, runs, reviewLink }: Pick<Props, "detail" | "reviewLink" | "runs">) {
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
	const { live, review } = detail.data;
	const status = live?.status ?? review.status;
	const running = isActiveReview(status);
	const feedback = review.feedbackAfterReview;
	const sentence = endedEarly(status) ? feedbackSentenceAfterEarlyEnd : feedbackSentence;
	const work = sentence(feedback, "work");
	const personal = sentence(feedback, "personal");
	const description =
		status === "RUNNING"
			? "The review is running."
			: definitionFor(OWN_REVIEW_STATUS_DEFS, status).description;
	return (
		<div className="space-y-3">
			<p role="status">
				{live?.stopping === true ? "Hephaestus is stopping the review." : description}
			</p>
			{live === null && (
				<p className="text-muted-foreground">
					You asked for this review. You cannot open its work now, so you see only the state of the
					review.
				</p>
			)}
			{live !== null && live.workflows.length > 0 && (
				<Section level={3} size="sm" title="Workflows">
					<ReviewWorkflows workflows={live.workflows} own />
				</Section>
			)}
			<ul className="divide-y">
				{live?.practices.map((p) => {
					const def = reviewPracticeStatusDef(p.status, p.reason ?? null);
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
							<div className="text-muted-foreground">{reason ?? def.description}</div>
						</li>
					);
				})}
			</ul>
			{!running && (work !== undefined || personal !== undefined) && (
				<Section level={3} size="sm" title="Feedback">
					<div>{work}</div>
					<div>{personal}</div>
				</Section>
			)}
			{live !== null && (reviewLink !== undefined || runs !== undefined) && (
				<div className="flex flex-wrap gap-3">
					{reviewLink}
					{runs}
				</div>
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
	runs,
	reviewLink,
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
				description="Open a review to see which workflows Hephaestus ran and where your feedback went."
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
					{progress({ detail, reviewLink, runs })}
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
									open && detail.status === "ready"
										? (detail.data.live?.status ?? detail.data.review.status)
										: row.status;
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
											{open && progress({ detail, reviewLink, runs })}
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
