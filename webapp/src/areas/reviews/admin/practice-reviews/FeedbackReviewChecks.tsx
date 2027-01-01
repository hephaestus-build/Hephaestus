import { MessageSquareTextIcon } from "lucide-react";
import { ItemScope } from "@/integrations/items/ItemReference";
import {
	describeText,
	referenceScope,
	emptyScope,
	type RefIndex,
} from "@/integrations/items/ladder";

import { cn } from "cn";
import type { ReviewFeedback } from "@/api/types.gen";
import {
	RecordDayTable,
	type RecordTableColumn,
	RecordTimeCell,
} from "@/areas/reviews/practice-trace/RecordTable";
import { ReviewItemCell } from "@/areas/reviews/practice-trace/ReviewDayTable";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import {
	WITHHOLDING_FAMILY_DEFS,
	withholdingFamily,
	withholdingReasonSentence,
} from "@/areas/reviews/vocabulary/withholding-defs";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { StatusLabel } from "@/components/practice-vocabulary/StatusTooltip";
import { TableCell } from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { FEEDBACK_LOCATION_DEFS } from "@/integrations/items/feedback-location-defs";
import { formatDayTime } from "@/lib/dates";
import { lowerFirst } from "@/lib/text";

import { RecordChecks, type RecordChecksStatus, type RecordChecksWords } from "./RecordChecks";
import { RecordRowActions, ROW_ACTIONS_COLUMN, ROW_OPEN_COLUMN } from "./RecordRowActions";
import { developerLabel } from "./review-format";
import { feedbackLevel } from "./review-levels";
import { ReviewPerson } from "./ReviewPerson";
import { useTracked } from "./use-tracked";

/** A filtered empty state has to carry the way out of itself. */
export type FeedbackReviewChecksState =
	| Exclude<RecordChecksStatus, { status: "ready" }>
	| { status: "ready"; feedback: ReviewFeedback[] };

export interface FeedbackReviewChecksProps {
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

const FEEDBACK_WORDS: RecordChecksWords = {
	errorTitle: "We could not load feedback",
	icon: MessageSquareTextIcon,
	emptyTitle: "No feedback listed",
	filteredTitle: "No feedback matches these filters",
	emptyDescription: "This list covers feedback on the work and on practice pages.",
};

/** Feedback by day, drawn as the Reviews table draws reviews. */
export function FeedbackReviewChecks({ state, loadingMore }: FeedbackReviewChecksProps) {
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
			<RecordChecks
				state={state}
				aria-label={LIST_LABEL}
				columns={FEEDBACK_COLUMNS}
				words={FEEDBACK_WORDS}
			>
				{(empty) => (
					<RecordDayTable
						aria-label={LIST_LABEL}
						columns={FEEDBACK_COLUMNS}
						rows={state.status === "ready" ? state.feedback : []}
						dateOf={(item) => item.createdAt}
						rowKey={(item) => item.id}
						renderRow={(item) => <FeedbackRow feedback={item} scope={scope} />}
						empty={empty}
						loadingMore={loadingMore}
					/>
				)}
			</RecordChecks>
		</ItemScope>
	);
}

export interface FeedbackRowProps {
	feedback: ReviewFeedback;
	scope?: RefIndex;
}

export function feedbackRowName(feedback: ReviewFeedback, scope: RefIndex = emptyScope): string {
	const location = lowerFirst(definitionFor(FEEDBACK_LOCATION_DEFS, feedback.location).label);
	const on =
		feedback.item === null
			? ""
			: ` on ${describeText(feedback.item.reference, "placed", undefined, scope)}`;
	const who = feedback.person === null ? "a developer" : developerLabel(feedback.person);
	return `for ${who}${on}, ${location}`;
}

export function FeedbackRow({ feedback, scope }: FeedbackRowProps) {
	const today = new Date(useNow());
	const tracked = useTracked({ kind: "feedback", id: feedback.id });
	const name = feedbackRowName(feedback, scope);
	const when = formatDayTime(feedback.createdAt, today);
	const delivery = deliveryOutcome(feedback);
	const withdrawal = withdrawalMark(feedback);
	const status =
		withdrawal === undefined
			? delivery.label
			: `${delivery.label}, ${withdrawal.label.toLowerCase()}`;
	const location = definitionFor(FEEDBACK_LOCATION_DEFS, feedback.location);
	const LocationIcon = location.icon;
	return (
		<PracticeTableRow
			link={{
				text: "Open feedback",
				name: `Feedback ${name}, ${status}, ${when}`,
				render: <DetailStackLink entry={feedbackLevel(feedback.id)} single />,
			}}
			variant={tracked ? "highlighted" : undefined}
			action={
				<RecordRowActions
					rowId={feedback.id}
					record={{ kind: "feedback", id: feedback.id }}
					reviewId={feedback.reviewId}
					name={`feedback ${name}, ${status}, ${when}`}
				/>
			}
		>
			<RecordTimeCell at={feedback.createdAt} />
			<TableCell className="align-top text-xs whitespace-normal">
				<span className="inline-flex min-w-0 items-center gap-1.5">
					<LocationIcon
						aria-hidden
						className={cn("size-3.5 shrink-0", statusToneClass(location.badgeVariant))}
					/>
					<span className="min-w-0 break-words">{location.label}</span>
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
