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

const ANSWER_NOTE_LABEL: Record<string, string> = {
	ADDRESSED: "What did you change?",
	NOT_APPLICABLE: "Why does this not fit your work?",
};

export function SavedFeedbackResponse({
	response,
	pending,
	answerDraft,
	editRating,
	onEditAnswer,
	onEditRating,
	onSave,
	onCancel,
}: {
	response: FeedbackResponse;
	pending?: boolean;
	answerDraft?: FeedbackResolution;
	editRating?: boolean;
	onEditAnswer?: (resolution: FeedbackResolution) => void;
	onEditRating?: (usefulness: FeedbackUsefulness) => void;
	onSave?: (note: string) => void;
	onCancel?: () => void;
}) {
	const today = new Date(useNow());
	const { resolution, comment, answeredAt, usefulness, ratingNote, ratedAt } = response;
	const hasResponse = resolution !== undefined || usefulness !== undefined;
	if (!hasResponse && answerDraft === undefined) {
		return null;
	}
	return (
		<div className="space-y-3 border-t px-4 py-3 text-sm">
			{hasResponse && (
				<dl className="grid gap-3 sm:grid-cols-2">
					{resolution !== undefined && (
						<div className="space-y-0.5">
							<dt className="font-medium">Your answer</dt>
							<dd>
								{definitionFor(FEEDBACK_RESOLUTION_DEFS, resolution, UNKNOWN_STATUS_DEF).label}
								{answeredAt && ` · ${formatDayTime(answeredAt, today)}`}
							</dd>
							{comment !== undefined && (
								<dd className="wrap-anywhere whitespace-pre-wrap text-muted-foreground">
									{comment}
								</dd>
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
			)}
			{answerDraft !== undefined && (
				<FeedbackResponseForm
					name="Private answer note"
					label={ANSWER_NOTE_LABEL[answerDraft] ?? "Private answer note"}
					placeholder="Optional private note"
					submitLabel={answerDraft === resolution ? "Save answer note" : "Save answer"}
					initialComment={answerDraft === resolution ? comment : undefined}
					pending={pending}
					onSave={onSave}
					onCancel={onCancel}
				/>
			)}
			{editRating === true && usefulness !== undefined && (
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
