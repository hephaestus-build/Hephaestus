import { MessageSquareTextIcon } from "lucide-react";
import type { ReactElement } from "react";
import { ItemScope } from "@/domain/items/ItemReference";
import { describeText, referenceScope, type RefIndex } from "@/domain/items/ladder";

import type { ReviewFeedback } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PracticeTableRow } from "@/components/patterns/results/RecordRow";
import {
	RecordDayTable,
	type RecordTableColumn,
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
} from "@/components/patterns/results/RecordTable";
import { TableCell } from "@/components/ui/table";
import { StatusLabel } from "@/domain/learning/StatusTooltip";
import { formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { RecordTimeCell } from "@/modules/reviews/history/shared/RecordTimeCell";
import { ReviewItemCell } from "@/modules/reviews/history/shared/ReviewItemCell";

import {
	RecordListState,
	type RecordListStatus,
	type RecordListWords,
} from "@/components/patterns/results/RecordListState";

import { feedbackLevel } from "@/modules/reviews/history/shared/record-levels";
import { developerLabel, ReviewPerson } from "@/modules/reviews/history/shared/ReviewPerson";
import { feedbackDelivery } from "./feedback-delivery-defs";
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
	{ label: "Delivered", className: "w-24 whitespace-nowrap" },
	{ label: "Work" },
	{ label: "Developer", className: "w-44" },
	{ label: "Status", className: "w-36" },
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
];

const FEEDBACK_WORDS: RecordListWords = {
	errorTitle: "We could not load feedback",
	icon: MessageSquareTextIcon,
	emptyTitle: "No feedback listed",
	filteredTitle: "No feedback matches these filters",
	emptyDescription: "This list covers feedback that reached the work.",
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
						dateOf={(item) => item.deliveredAt}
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
	const on =
		feedback.item === null
			? ""
			: ` on ${describeText(feedback.item.reference, "placed", undefined, scope)}`;
	const who = feedback.person === null ? "a developer" : developerLabel(feedback.person);
	return `for ${who}${on}`;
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
	const when = formatDayTime(feedback.deliveredAt, today);
	const delivery = feedbackDelivery(feedback);
	const label = `${name}, ${delivery.label}, ${when}`;
	return (
		<PracticeTableRow
			link={{
				text: "Open feedback",
				name: `Feedback ${label}`,
				render: <DetailStackLink entry={feedbackLevel(feedback.id)} single />,
			}}
			variant={tracked ? "highlighted" : undefined}
			action={actions(feedback, `feedback ${label}`)}
		>
			<RecordTimeCell at={feedback.deliveredAt} />
			{feedback.item === null ? (
				<TableCell className="align-top text-xs text-muted-foreground">No reviewed work</TableCell>
			) : (
				<ReviewItemCell item={feedback.item} linked={false} />
			)}
			<TableCell className="align-top whitespace-normal">
				<ReviewPerson person={feedback.person} />
			</TableCell>
			<TableCell className="align-top whitespace-normal">
				<StatusLabel def={delivery} className="text-xs font-medium" />
			</TableCell>
		</PracticeTableRow>
	);
}
