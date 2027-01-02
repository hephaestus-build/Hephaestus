import { type ReactElement, useState } from "react";

import type { FeedbackResponseRequest, OwnFeedbackRef } from "@/api/types.gen";

import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import {
	FEEDBACK_RESOLUTION_DEFS,
	RESPONSE_TONE,
	type KnownFeedbackResolution,
} from "@/domain/feedback/feedback-resolution-defs";
import {
	UNKNOWN_USEFULNESS_DEF,
	FEEDBACK_USEFULNESS_DEFS,
} from "@/domain/feedback/feedback-usefulness-defs";
import { ADMINS_CAN_READ, FeedbackResponseForm } from "@/domain/feedback/FeedbackResponseForm";
import { REMOVE_COMMENT_CHOICE } from "@/domain/items/comment-removal";
import { WORK_READERS_SEE_REASON, WORK_READERS_SEE_THIS } from "@/domain/reviews/dispute-readers";
import { formatShortDay } from "@/lib/dates";
import { hasText } from "@/lib/text";
import {
	adminsCanReadResponse,
	type FeedbackResponseControls,
	isEmptyFeedbackResponse,
} from "@/modules/mentoring/conversations/feedback-response";
import {
	exposedFeedback,
	isPartialDelivery,
	partialDeliveryDescription,
} from "@/modules/mentoring/conversations/own-delivery-state-defs";

import { linkedCopies } from "./own-copy-on-the-work";

export interface OwnFeedbackListProps {
	feedback: OwnFeedbackRef[];
	/** Absent where the reader may not respond, which leaves no response controls. */
	responses?: FeedbackResponseControls;
	/** The way to the review that one piece of feedback came from. Absent on the page of that review. */
	reviewLink?: (feedbackId: string) => ReactElement;
}

/**
 * The reader's feedback from a review: only feedback with a recorded first exposure.
 */
export function OwnFeedbackList({ feedback: given, responses, reviewLink }: OwnFeedbackListProps) {
	const feedback = exposedFeedback(given);
	if (feedback.length === 0) {
		return null;
	}
	return (
		<ul aria-label="Your feedback" className="flex min-w-0 flex-col gap-3">
			{feedback.map((piece) => (
				<li key={piece.id} className="flex min-w-0 flex-col gap-2.5">
					<p className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
						<StatusBadge def={definitionFor(FEEDBACK_DESTINATION_DEFS, piece.destination)} />
						{piece.deliveredAt !== undefined && (
							<span>
								{isPartialDelivery(piece) ? "First appeared" : "Delivered"}{" "}
								{formatShortDay(piece.deliveredAt)}
							</span>
						)}
					</p>
					{isPartialDelivery(piece) && (
						<p className="text-sm">{partialDeliveryDescription(piece)}</p>
					)}
					<CopyLinks feedback={piece} />
					{reviewLink && (
						<p className="text-sm">
							<InlineLink render={reviewLink(piece.id)}>Open the review</InlineLink>
						</p>
					)}
					{responses !== undefined && piece.deliveredAt !== undefined && (
						<FeedbackResponse feedback={piece} responses={responses} />
					)}
				</li>
			))}
		</ul>
	);
}

function CopyLinks({ feedback }: { feedback: OwnFeedbackRef }) {
	const linksToCopies = linkedCopies(feedback.copies);
	const [first] = linksToCopies;
	if (!first) {
		return null;
	}
	if (linksToCopies.length === 1) {
		return (
			<p className="text-sm">
				<InlineLink href={first.url} external>
					Read the feedback comment
				</InlineLink>
			</p>
		);
	}
	return (
		<ul className="flex flex-wrap gap-x-3 gap-y-1 text-sm">
			{linksToCopies.map(({ id, url }, index) => (
				<li key={id}>
					<InlineLink href={url} external>
						Read feedback comment {index + 1}
					</InlineLink>
				</li>
			))}
		</ul>
	);
}

/** The note form of each answer. */
const RESPONSE_LABELS: Record<KnownFeedbackResolution, { name: string; label: string }> = {
	ADDRESSED: { name: "What you changed", label: "Anything to add?" },
	DISAGREE: { name: "Why you disagree", label: "Why do you disagree?" },
	NOT_APPLICABLE: { name: "Why this does not apply", label: "Anything to add?" },
};

interface FeedbackResponseProps {
	feedback: OwnFeedbackRef;
	responses: FeedbackResponseControls;
}

function FeedbackResponse({ feedback, responses }: FeedbackResponseProps) {
	const [pendingResolution, setPendingResolution] = useState<KnownFeedbackResolution>();
	const isPending = responses.pendingResponses.has(feedback.id);
	// Keep the pending response visible until it settles so controls do not jump between old and new answers.
	const current = responses.responseOf(feedback.id, feedback.response);
	const disagrees = (pendingResolution ?? current.resolution) === "DISAGREE";
	const adminsCanRead = !disagrees && adminsCanReadResponse(feedback.response);
	const otherReaders = adminsCanRead ? ADMINS_CAN_READ : undefined;
	const readers = disagrees ? WORK_READERS_SEE_THIS : otherReaders;
	const shownResolution = pendingResolution ?? current.resolution;
	const write = async (change: FeedbackResponseRequest) =>
		responses.write(feedback.id, feedback.response, change);
	const chooseResolution = (resolution: KnownFeedbackResolution) => {
		// Pressing the draft again, or the recorded answer behind it, drops only the draft.
		if (
			pendingResolution !== undefined &&
			(resolution === pendingResolution || resolution === current.resolution)
		) {
			setPendingResolution(undefined);
			return;
		}
		if (resolution === current.resolution) {
			void write({ resolution: undefined, comment: undefined });
			return;
		}
		setPendingResolution(resolution);
	};
	// The draft stays open until it is saved, so a failed save loses nothing that the reader typed.
	const record = async (comment: string | undefined, removeComment = false) => {
		if (pendingResolution === undefined) {
			return;
		}
		const removal = removeComment ? { removeComment } : {};
		if (await write({ resolution: pendingResolution, comment, ...removal })) {
			setPendingResolution(undefined);
		}
	};
	const destination = definitionFor(
		FEEDBACK_DESTINATION_DEFS,
		feedback.destination,
	).label.toLowerCase();
	return (
		<div className="flex min-w-0 flex-col gap-2.5">
			<span className="text-sm text-muted-foreground">
				Your response
				{pendingResolution === undefined && readers !== undefined && `. ${readers}`}
			</span>
			<div className="flex flex-wrap items-center gap-2">
				<ToggleGroup
					aria-label={`Your response to the feedback ${destination}`}
					className="flex-wrap"
					spacing={2}
					value={shownResolution === undefined ? [] : [shownResolution]}
					variant="button"
					pending={isPending}
					// An answer is the person's own word about the feedback, so no page tool gives it.
					data-agent-confirm="Changes your answer to this feedback."
				>
					{statusValues(FEEDBACK_RESOLUTION_DEFS).map((value) => {
						const def = FEEDBACK_RESOLUTION_DEFS[value];
						return (
							<ToggleGroupItem
								key={value}
								pressedTone={RESPONSE_TONE[def.badgeVariant]}
								pending={isPending && shownResolution === value}
								value={value}
								onPressedChange={() => chooseResolution(value)}
							>
								<def.icon aria-hidden />
								{def.label}
							</ToggleGroupItem>
						);
					})}
				</ToggleGroup>
				{!isEmptyFeedbackResponse(current) && (
					<Button
						type="button"
						variant="quiet"
						size="sm"
						disabled={isPending}
						onClick={() => {
							setPendingResolution(undefined);
							responses.clear(feedback.id);
						}}
					>
						Clear response
					</Button>
				)}
			</div>
			{/* What the reader already said: the rating given on the feedback card, and the comment
			    sent with the response that stands. */}
			{(current.usefulness !== undefined || hasText(current.comment)) && (
				<p className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
					{current.usefulness !== undefined && (
						<StatusBadge
							def={definitionFor(
								FEEDBACK_USEFULNESS_DEFS,
								current.usefulness,
								UNKNOWN_USEFULNESS_DEF,
							)}
						/>
					)}
					{hasText(current.comment) && <q>{current.comment}</q>}
				</p>
			)}
			{pendingResolution !== undefined && (
				<FeedbackResponseForm
					key={pendingResolution}
					{...RESPONSE_LABELS[pendingResolution]}
					placeholder="Note (optional)"
					readers={disagrees ? WORK_READERS_SEE_REASON : otherReaders}
					submitLabel={pendingResolution === "DISAGREE" ? "Save disagreement" : "Save response"}
					removal={
						pendingResolution === "DISAGREE" &&
						feedback.copies.length > 0 &&
						feedback.destination === "ON_WORK"
							? REMOVE_COMMENT_CHOICE
							: undefined
					}
					pending={isPending}
					onSave={(comment, removeComment) => {
						void record(comment.trim() || undefined, removeComment);
					}}
					onCancel={() => setPendingResolution(undefined)}
				/>
			)}
		</div>
	);
}
