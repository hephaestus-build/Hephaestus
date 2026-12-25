import { useState } from "react";

import type { FeedbackResponseRequest, OwnFeedbackRef } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { ResponseButton, toneOf } from "@/components/common/ResponseButton";
import { ResponseCommentBand } from "@/components/common/ResponseCommentBand";
import { SectionLabel } from "@/components/common/SectionLabel";
import { definitionFor, statusValues } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import { REMOVE_COMMENT_CHOICE } from "@/components/practice-vocabulary/comment-removal";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import {
	FEEDBACK_RESOLUTION_DEFS,
	type KnownFeedbackResolution,
} from "@/components/practice-vocabulary/feedback-resolution-defs";
import {
	type FeedbackResponseControls,
	isEmptyFeedbackResponse,
} from "@/components/practice-vocabulary/feedback-response";
import {
	UNKNOWN_USEFULNESS_DEF,
	FEEDBACK_USEFULNESS_DEFS,
} from "@/components/practice-vocabulary/feedback-usefulness-defs";
import {
	exposedFeedback,
	isPartialDelivery,
	partialDeliveryDescription,
} from "@/components/practice-vocabulary/own-delivery-state-defs";
import { Button } from "@/components/ui/button";
import { ToggleGroup } from "@/components/ui/toggle-group";
import { formatShortDay } from "@/lib/dates";
import { hasText } from "@/lib/text";

export interface OwnFeedbackListProps {
	feedback: OwnFeedbackRef[];
	/** Absent where the reader may not respond, which leaves no response controls. */
	responses?: FeedbackResponseControls;
}

/**
 * The reader's feedback from a review: only feedback with a recorded first exposure.
 */
export function OwnFeedbackList({ feedback: given, responses }: OwnFeedbackListProps) {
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
					{responses !== undefined && piece.deliveredAt !== undefined && (
						<FeedbackResponse feedback={piece} responses={responses} />
					)}
				</li>
			))}
		</ul>
	);
}

function CopyLinks({ feedback }: { feedback: OwnFeedbackRef }) {
	const urls = feedback.copies.flatMap((copy) =>
		hasText(copy.externalUrl) ? [copy.externalUrl] : [],
	);
	if (urls.length === 0) {
		return null;
	}
	if (urls.length === 1) {
		return (
			<p className="text-sm">
				<InlineLink href={urls[0]} external>
					Read the feedback comment
				</InlineLink>
			</p>
		);
	}
	return (
		<ul className="flex flex-wrap gap-x-3 gap-y-1 text-sm">
			{urls.map((url, index) => (
				<li key={url}>
					<InlineLink href={url} external>
						Read feedback comment {index + 1}
					</InlineLink>
				</li>
			))}
		</ul>
	);
}

/** The note band of each answer. Every note, a disagreement's included, is the reader's alone. */
const NOTE_BAND: Record<KnownFeedbackResolution, { name: string; label: string }> = {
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
			<SectionLabel as="span" className="font-normal">
				Your response
			</SectionLabel>
			<div className="flex flex-wrap items-center gap-2">
				<ToggleGroup
					aria-label={`Your response to the feedback ${destination}`}
					className="flex-wrap"
					spacing={2}
					value={shownResolution === undefined ? [] : [shownResolution]}
					disabled={isPending}
					// An answer is the person's own word about the feedback, so no page tool gives it.
					data-agent-confirm="Changes your answer to this feedback."
				>
					{statusValues(FEEDBACK_RESOLUTION_DEFS).map((value) => {
						const def = FEEDBACK_RESOLUTION_DEFS[value];
						return (
							<ResponseButton
								key={value}
								tone={toneOf(def.badgeVariant)}
								value={value}
								onPressedChange={() => chooseResolution(value)}
							>
								{def.label}
							</ResponseButton>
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
				<ResponseCommentBand
					key={pendingResolution}
					{...NOTE_BAND[pendingResolution]}
					placeholder="Optional: a note to yourself"
					choice={
						pendingResolution === "DISAGREE" &&
						feedback.copies.length > 0 &&
						feedback.destination === "ON_WORK"
							? REMOVE_COMMENT_CHOICE
							: undefined
					}
					pending={isPending}
					sending={isPending}
					onSend={(comment, removeComment) => {
						void record(comment.trim() || undefined, removeComment);
					}}
					// A disagreement holds later feedback back, so Skip only closes its draft, as on the card.
					// Skip records the other answers without a note.
					onSkip={() => {
						if (pendingResolution === "DISAGREE") {
							setPendingResolution(undefined);
						} else {
							void record(undefined);
						}
					}}
				/>
			)}
		</div>
	);
}
