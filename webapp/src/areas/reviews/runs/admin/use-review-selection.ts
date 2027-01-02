import { skipToken, useQuery } from "@tanstack/react-query";
import { useReviewCheck } from "@/areas/reviews/runs/use-check-record";

import { getReviewOptions } from "@/api/@tanstack/react-query.gen";
import type { ItemRef, ReviewFeedbackDetail } from "@/api/types.gen";
import type { ReviewScope } from "@/areas/reviews/runs/admin/review-scope";
import {
	type ReviewSelection,
	readScopedRecord,
} from "@/areas/reviews/runs/admin/review-selection";
import type { ReviewSelectionName } from "@/areas/reviews/runs/admin/ReviewSelectionBar";
import { refText } from "@/domain/items/ladder";
import { resultSummary } from "@/domain/reviews/check-words";
import type { RecordRef } from "@/domain/reviews/review-runs";
import { formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { type PanelState, panelState } from "@/lib/panel-state";
import { selectionRecord } from "./record-selection";
import { developerLabel } from "./ReviewPerson";

export interface ReviewSelectionRead {
	/** The record the scope narrows to, tracked from the menu of a row or filtered by. */
	selection: ReviewSelection | undefined;
	/** It was tracked from the menu of a row: the selection bar shows it, not a filter pill. */
	picked: boolean;
	/** What the selection bar calls it. */
	name: ReviewSelectionName;
	/** What a filter pill calls it, after the kind it names: "#12 · 7 Oct, 14:02" for a review. */
	filterName: string | undefined;
	/** The tracked record, whose trace "Show trace" opens. */
	trace: RecordRef | undefined;
}

type SelectionScope = Pick<
	ReviewScope,
	"reviewId" | "checkId" | "feedbackId" | "selectedPractice" | "itemId" | "selected"
>;

/** The records that other modules own. The host reads the one that the scope names. */
export interface SelectedRecords {
	item: PanelState<{ item: ItemRef }>;
	feedback: PanelState<{ feedback: Pick<ReviewFeedbackDetail, "person" | "createdAt"> }>;
	practice: PanelState<{ name: string }>;
}

export function useReviewSelection(
	workspaceSlug: string,
	scope: SelectionScope,
	records: SelectedRecords,
): ReviewSelectionRead {
	const read = useRecordRead(workspaceSlug, scope, records);
	const title = read.name.status === "ready" ? read.name.name : undefined;
	return {
		...read,
		filterName: read.selection?.kind === "review" ? title?.replace(REVIEW_NAME_PREFIX, "") : title,
	};
}

/** The selection bar says "Review of #12 · …"; a pill already says "Review:". */
const REVIEW_NAME_PREFIX = /^Review of /u;

function useRecordRead(
	workspaceSlug: string,
	scope: SelectionScope,
	records: SelectedRecords,
): Omit<ReviewSelectionRead, "filterName"> {
	const selection = readScopedRecord(scope);
	const picked = selection !== undefined && scope.selected === true;
	const nowMs = useNow();
	const path = { workspaceSlug };

	const checkId = selection?.kind === "check" ? selection.checkId : undefined;
	const check = useReviewCheck(workspaceSlug, checkId);

	const reviewId = selection?.kind === "review" ? selection.reviewId : undefined;
	const reviewOptions = getReviewOptions({ path: { ...path, reviewId: reviewId ?? "" } });
	const reviewQuery = useQuery({
		...reviewOptions,
		queryFn: reviewId === undefined ? skipToken : reviewOptions.queryFn,
	});

	const trace = selection === undefined ? undefined : selectionRecord(selection);

	switch (selection?.kind) {
		case undefined: {
			return { selection, picked, name: { status: "loading" }, trace: undefined };
		}
		case "item": {
			return {
				selection,
				picked,
				name: named(records.item, ({ item: { reference } }) => ({
					name: refText(reference, "placed"),
					reference,
				})),
				trace,
			};
		}
		case "review": {
			return {
				selection,
				picked,
				name: panelState(reviewQuery, (review) => {
					const time = formatDayTime(review.createdAt, new Date(nowMs));
					return {
						status: "ready" as const,
						name: `Review of ${refText(review.item.reference, "short")} · ${time}`,
						reference: review.item.reference,
						time,
					};
				}),
				trace,
			};
		}
		case "check": {
			return {
				selection,
				picked,
				name:
					check.status === "ready"
						? { status: "ready", name: resultSummary({ summary: check.data.summary ?? undefined }) }
						: check,
				trace,
			};
		}
		case "feedback": {
			return {
				selection,
				picked,
				name: named(records.feedback, ({ feedback }) => ({
					name: `${feedback.person === null ? "Feedback" : `Feedback for ${developerLabel(feedback.person)}`} · ${formatDayTime(feedback.createdAt, new Date(nowMs))}`,
				})),
				trace,
			};
		}
		case "practice": {
			return {
				selection,
				picked,
				name: records.practice,
				trace,
			};
		}
	}
}

/** What the selection bar calls a record that the host read. */
function named<TRecord extends object>(
	state: PanelState<TRecord>,
	nameOf: (record: TRecord) => { name: string; reference?: ItemRef["reference"] },
): ReviewSelectionName {
	return state.status === "ready" ? { status: "ready", ...nameOf(state) } : state;
}
