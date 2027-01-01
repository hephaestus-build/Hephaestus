import { ClipboardList } from "lucide-react";
import type { ReactNode } from "react";
import type { FollowedItemTrace, MyReview, ReviewLive } from "@/api/types.gen";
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
	profile?: ReactNode;
	runs?: ReactNode;
}

/**
 * What the review did. A review that ran to the end says how many checks the reader can read,
 * because those stand under the sentence. The review can hold more: the server sends only the
 * checks about the reader that they may see.
 */
function statusSentence(status: ReviewLive["status"], checks: number) {
	if (status === "RUNNING") {
		return "The review is running.";
	}
	if (status === "COMPLETE" && checks > 0) {
		return `The review ran to the end. It has ${checks === 1 ? "1 check" : `${checks} checks`} for you to read.`;
	}
	return definitionFor(OWN_REVIEW_STATUS_DEFS, status).description;
}

function progress({ detail, runs, profile }: Pick<Props, "detail" | "profile" | "runs">) {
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
	const checks = running ? [] : trace.checks;
	const feedback = review.feedbackAfterReview;
	const sentence = endedEarly(live.status) ? feedbackSentenceAfterEarlyEnd : feedbackSentence;
	const work = sentence(feedback, "work");
	const personal = sentence(feedback, "personal");
	const description = statusSentence(live.status, checks.length);
	const done = running ? "The review is still running." : "There is no check to show.";
	return (
		<div className="space-y-3">
			<p role="status">{live.stopping ? "Hephaestus is stopping the review." : description}</p>
			<ul className="divide-y">
				{live.practices
					.filter((p) => !checks.some((r) => r.practiceSlug === p.slug))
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
				{checks.map((check) => (
					<li key={check.id} className="space-y-1 py-3">
						<div className="flex flex-wrap items-center gap-2">
							<h3 className="font-medium">{check.practiceName}</h3>
							<StatusBadge def={definitionFor(OUTCOME_DEFS, check.outcome)} />
						</div>
						{check.summary !== undefined && <p>{check.summary}</p>}
						{check.problems.length > 0 && (
							<ul
								aria-label={`Findings of ${check.practiceName}`}
								className="list-disc space-y-0.5 ps-5 text-muted-foreground"
							>
								{check.problems.map((finding) => (
									<li key={finding.id}>{finding.summary}</li>
								))}
							</ul>
						)}
					</li>
				))}
			</ul>
			{!running && checks.length === 0 && live.practices.length === 0 && (
				<p>There is no check to show.</p>
			)}
			{!running && (work !== undefined || personal !== undefined) && (
				<Section level={3} size="sm" title="Feedback">
					<div>{work}</div>
					<div>{personal}</div>
				</Section>
			)}
			{checks.length > 0 && profile}
			{runs !== undefined && <div className="flex flex-wrap gap-3">{runs}</div>}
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
					{progress({ detail, profile, runs })}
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
											{open && progress({ detail, profile, runs })}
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
