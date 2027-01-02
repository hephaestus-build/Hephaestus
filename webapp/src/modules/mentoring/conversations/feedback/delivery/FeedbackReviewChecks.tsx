import { MessageSquareTextIcon } from "lucide-react";
import type { ReactElement } from "react";
import { ItemScope } from "@/domain/items/ItemReference";
import { describeText, referenceScope, type RefIndex } from "@/domain/items/ladder";

import { cn } from "cn";
import type { ReviewFeedback } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PracticeTableRow } from "@/components/patterns/results/RecordRow";
import {
	RecordDayTable,
	type RecordTableColumn,
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
} from "@/components/patterns/results/RecordTable";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { TableCell } from "@/components/ui/table";
import { StatusLabel } from "@/domain/learning/StatusTooltip";
import { formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { lowerFirst } from "@/lib/text";
import {
	deliveryOutcome,
	withdrawalMark,
} from "@/modules/mentoring/conversations/delivery-state-defs";
import { feedbackDestinationDef } from "@/modules/mentoring/conversations/feedback-destination";
import {
	WITHHOLDING_FAMILY_DEFS,
	withholdingFamily,
	withholdingReasonSentence,
} from "@/modules/mentoring/conversations/feedback/delivery/withholding-defs";
import { RecordTimeCell } from "@/modules/reviews/history/shared/RecordTimeCell";
import { ReviewItemCell } from "@/modules/reviews/history/shared/ReviewItemCell";

import {
	RecordListState,
	type RecordListStatus,
	type RecordListWords,
} from "@/components/patterns/results/RecordListState";

import { feedbackLevel } from "@/modules/reviews/history/shared/record-levels";
import { developerLabel, ReviewPerson } from "@/modules/reviews/history/shared/ReviewPerson";
import { FEEDBACK_PAGE_SIZE } from "./feedback-filter";

/** A filtered empty state has to carry the way out of itself. */
export type FeedbackReviewChecksState =
	| Exclude<RecordListStatus, { status: "ready" }>
	| { status: "ready"; feedback: ReviewFeedback[] };

/** What the page around the feedback knows about its rows. */
export interface FeedbackRowsContext {
	/** The menu of a row; `name` tells it apart from the menus of the other rows. */
	rowActions: (feedback: ReviewFeedback, name: string) => ReactElement;
	/** The feedback that the lists are narrowed to; its row is marked. */
	trackedId?: string;
}

export interface FeedbackReviewChecksProps extends FeedbackRowsContext {
	state: FeedbackReviewChecksState;
	/** Placeholder rows after the feedback while the next page loads. */
	loadingMore?: number;
}

const LIST_LABEL = "Feedback";

/** The heads of the Feedback table, which every row below fills. */
export const FEEDBACK_COLUMNS: readonly RecordTableColumn[] = [
	{ label: "Composed", className: "w-24 whitespace-nowrap" },
	{ label: "Destination", className: "w-36" },
	{ label: "Work" },
	{ label: "Developer", className: "w-44" },
	{ label: "Delivery", className: "w-56" },
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
];

const FEEDBACK_WORDS: RecordListWords = {
	errorTitle: "We could not load feedback",
	icon: MessageSquareTextIcon,
	emptyTitle: "No feedback listed",
	filteredTitle: "No feedback matches these filters",
	emptyDescription: "This list covers feedback on the work and on practice pages.",
};

/** Feedback by day, drawn as the Reviews table draws reviews. */
export function FeedbackReviewChecks({
	state,
	loadingMore,
	rowActions,
	trackedId,
}: FeedbackReviewChecksProps) {
	const references =
		state.status === "ready"
			? state.feedback.flatMap(({ item, person }) => [
					...(item ? [item.reference] : []),
					...(person?.identities ?? []),
				])
			: [];
	const scope = referenceScope(references);
	return (
		<ItemScope items={references}>
			<RecordListState
				state={state}
				aria-label={LIST_LABEL}
				columns={FEEDBACK_COLUMNS}
				loadingRows={FEEDBACK_PAGE_SIZE}
				words={FEEDBACK_WORDS}
			>
				{(empty) => (
					<RecordDayTable
						aria-label={LIST_LABEL}
						columns={FEEDBACK_COLUMNS}
						rows={state.status === "ready" ? state.feedback : []}
						dateOf={(item) => item.createdAt}
						rowKey={(item) => item.id}
						renderRow={(item) => (
							<FeedbackRow
								feedback={item}
								scope={scope}
								actions={rowActions}
								tracked={item.id === trackedId}
							/>
						)}
						empty={empty}
						loadingMore={loadingMore}
					/>
				)}
			</RecordListState>
		</ItemScope>
	);
}

function feedbackRowName(feedback: ReviewFeedback, scope: RefIndex): string {
	const destination = lowerFirst(feedbackDestinationDef(feedback).label);
	const on =
		feedback.item === null
			? ""
			: ` on ${describeText(feedback.item.reference, "placed", undefined, scope)}`;
	const who = feedback.person === null ? "a developer" : developerLabel(feedback.person);
	return `for ${who}${on}, ${destination}`;
}

function FeedbackRow({
	feedback,
	scope,
	actions,
	tracked,
}: {
	feedback: ReviewFeedback;
	scope: RefIndex;
	actions: FeedbackRowsContext["rowActions"];
	tracked: boolean;
}) {
	const today = new Date(useNow());
	const name = feedbackRowName(feedback, scope);
	const when = formatDayTime(feedback.createdAt, today);
	const delivery = deliveryOutcome(feedback);
	const withdrawal = withdrawalMark(feedback);
	const status =
		withdrawal === undefined
			? delivery.label
			: `${delivery.label}, ${withdrawal.label.toLowerCase()}`;
	const destination = feedbackDestinationDef(feedback);
	const DestinationIcon = destination.icon;
	return (
		<PracticeTableRow
			link={{
				text: "Open feedback",
				name: `Feedback ${name}, ${status}, ${when}`,
				render: <DetailStackLink entry={feedbackLevel(feedback.id)} single />,
			}}
			variant={tracked ? "highlighted" : undefined}
			action={actions(feedback, `feedback ${name}, ${status}, ${when}`)}
		>
			<RecordTimeCell at={feedback.createdAt} />
			<TableCell className="align-top text-xs whitespace-normal">
				<span className="inline-flex min-w-0 items-center gap-1.5">
					<DestinationIcon
						aria-hidden
						className={cn("size-3.5 shrink-0", statusToneClass(destination.badgeVariant))}
					/>
					<span className="min-w-0 break-words">{destination.label}</span>
				</span>
			</TableCell>
			{feedback.item === null ? (
				<TableCell className="align-top text-xs text-muted-foreground">No reviewed work</TableCell>
			) : (
				<ReviewItemCell item={feedback.item} linked={false} />
			)}
			<TableCell className="align-top whitespace-normal">
				<ReviewPerson person={feedback.person} />
			</TableCell>
			<TableCell className="align-top whitespace-normal">
				<span className="flex min-w-0 flex-col items-start gap-1">
					<StatusLabel def={delivery} className="text-xs font-medium" />
					{withdrawal !== undefined && (
						<StatusLabel def={withdrawal} className="text-xs text-muted-foreground" />
					)}
					{feedback.state === "WITHHELD" && feedback.stopReason !== null && (
						<span title={withholdingReasonSentence(feedback.stopReason)}>
							<StatusLabel
								def={definitionFor(WITHHOLDING_FAMILY_DEFS, withholdingFamily(feedback.stopReason))}
								className="text-xs text-muted-foreground"
							/>
						</span>
					)}
				</span>
			</TableCell>
		</PracticeTableRow>
	);
}
