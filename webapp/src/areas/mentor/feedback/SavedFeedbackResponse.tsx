import type { FeedbackResolution, FeedbackResponse, FeedbackUsefulness } from "@/api/types.gen";
import { definitionFor, UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";
import { FEEDBACK_RESOLUTION_DEFS } from "@/components/practice-vocabulary/feedback-resolution-defs";
import {
	FEEDBACK_USEFULNESS_DEFS,
	UNKNOWN_USEFULNESS_DEF,
} from "@/components/practice-vocabulary/feedback-usefulness-defs";
import { FeedbackResponseForm } from "@/components/practice-vocabulary/FeedbackResponseForm";
import { Button } from "@/components/ui/button";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";

export function SavedFeedbackResponse({
	response,
	pending,
	edit,
	onEditAnswer,
	onEditRating,
	onSave,
	onCancel,
}: {
	response: FeedbackResponse;
	pending?: boolean;
	edit?: "answer" | "rating";
	onEditAnswer?: (resolution: FeedbackResolution) => void;
	onEditRating?: (usefulness: FeedbackUsefulness) => void;
	onSave?: (note: string) => void;
	onCancel?: () => void;
}) {
	const today = new Date(useNow());
	const { resolution, comment, answeredAt, usefulness, ratingNote, ratedAt } = response;
	if (resolution === undefined && usefulness === undefined) {
		return null;
	}
	return (
		<div className="space-y-3 border-t px-4 py-3 text-sm">
			<dl className="grid gap-3 sm:grid-cols-2">
				{resolution !== undefined && (
					<div className="space-y-0.5">
						<dt className="font-medium">Your answer</dt>
						<dd>
							{definitionFor(FEEDBACK_RESOLUTION_DEFS, resolution, UNKNOWN_STATUS_DEF).label}
							{answeredAt && ` · ${formatDayTime(answeredAt, today)}`}
						</dd>
						{comment !== undefined && (
							<dd className="wrap-anywhere whitespace-pre-wrap text-muted-foreground">{comment}</dd>
						)}
						{onEditAnswer && (
							<dd>
								<Button
									variant="ghost"
									size="sm"
									disabled={pending}
									onClick={() => onEditAnswer(resolution)}
								>
									{comment === undefined ? "Add private answer note" : "Edit private answer note"}
								</Button>
							</dd>
						)}
					</div>
				)}
				{usefulness !== undefined && (
					<div className="space-y-0.5">
						<dt className="font-medium">Your rating</dt>
						<dd>
							{definitionFor(FEEDBACK_USEFULNESS_DEFS, usefulness, UNKNOWN_USEFULNESS_DEF).label}
							{ratedAt && ` · ${formatDayTime(ratedAt, today)}`}
						</dd>
						{ratingNote !== undefined && (
							<dd className="wrap-anywhere whitespace-pre-wrap text-muted-foreground">
								{ratingNote}
							</dd>
						)}
						{onEditRating && (
							<dd>
								<Button
									variant="ghost"
									size="sm"
									disabled={pending}
									onClick={() => onEditRating(usefulness)}
								>
									{ratingNote === undefined ? "Add rating note" : "Edit rating note"}
								</Button>
							</dd>
						)}
					</div>
				)}
			</dl>
			{edit === "answer" && resolution !== undefined && (
				<FeedbackResponseForm
					name="Private answer note"
					label="Private answer note"
					placeholder="What did you change, or why does it not apply?"
					submitLabel="Save answer note"
					initialComment={comment}
					pending={pending}
					onSave={onSave}
					onCancel={onCancel}
				/>
			)}
			{edit === "rating" && usefulness !== undefined && (
				<FeedbackResponseForm
					key="rating"
					name="Rating note"
					label="Rating note"
					placeholder="What made this feedback helpful or unhelpful?"
					submitLabel="Save rating note"
					initialComment={ratingNote}
					pending={pending}
					onSave={onSave}
					onCancel={onCancel}
				/>
			)}
		</div>
	);
}
