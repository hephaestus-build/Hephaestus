import { skipToken, useQuery } from "@tanstack/react-query";

import {
	getItemEvaluationTraceOptions,
	getReviewFeedbackOptions,
	getReviewOptions,
	getReviewCheckOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";

import { developerLabel } from "@/areas/reviews/runs/admin/review-format";
import { selectionRecord } from "@/areas/reviews/runs/admin/review-layers";
import type { ReviewScope } from "@/areas/reviews/runs/admin/review-scope";
import {
	type ReviewSelection,
	readScopedRecord,
} from "@/areas/reviews/runs/admin/review-selection";
import type { ReviewSelectionName } from "@/areas/reviews/runs/admin/ReviewSelectionBar";
import { refText } from "@/domain/items/ladder";
import { resultSummary } from "@/domain/reviews/check-words";
import { type RecordRef } from "@/domain/reviews/review-runs";
import { formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { panelState } from "@/lib/panel-state";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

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

export function useReviewSelection(
	workspaceSlug: string,
	scope: SelectionScope,
): ReviewSelectionRead {
	const read = useRecordRead(workspaceSlug, scope);
	const named = read.name.status === "ready" ? read.name.name : undefined;
	return {
		...read,
		filterName: read.selection?.kind === "review" ? named?.replace(REVIEW_NAME_PREFIX, "") : named,
	};
}

/** The selection bar says "Review of #12 · …"; a pill already says "Review:". */
const REVIEW_NAME_PREFIX = /^Review of /u;

function useRecordRead(
	workspaceSlug: string,
	scope: SelectionScope,
): Omit<ReviewSelectionRead, "filterName"> {
	const selection = readScopedRecord(scope);
	const picked = selection !== undefined && scope.selected === true;
	const nowMs = useNow();
	const path = { workspaceSlug };

	const checkId = selection?.kind === "check" ? selection.checkId : undefined;
	const check = useEvidenceRead({
		...getReviewCheckOptions({ path: { ...path, checkId: checkId ?? "" } }),
		enabled: checkId !== undefined,
	});

	const reviewId = selection?.kind === "review" ? selection.reviewId : undefined;
	const reviewOptions = getReviewOptions({ path: { ...path, reviewId: reviewId ?? "" } });
	const reviewQuery = useQuery({
		...reviewOptions,
		queryFn: reviewId === undefined ? skipToken : reviewOptions.queryFn,
	});

	const feedbackId = selection?.kind === "feedback" ? selection.feedbackId : undefined;
	const feedbackOptions = getReviewFeedbackOptions({
		path: { ...path, feedbackId: feedbackId ?? "" },
	});
	const feedbackQuery = useQuery({
		...feedbackOptions,
		queryFn: feedbackId === undefined ? skipToken : feedbackOptions.queryFn,
	});

	const practicesOptions = listPracticesOptions({ path });
	const practicesQuery = useQuery({
		...practicesOptions,
		queryFn: selection?.kind === "practice" ? practicesOptions.queryFn : skipToken,
	});

	const itemId = selection?.kind === "item" ? selection.itemId : undefined;
	const itemOptions = getItemEvaluationTraceOptions({ path: { ...path, itemId: itemId ?? "" } });
	const itemQuery = useQuery({
		...itemOptions,
		queryFn: itemId === undefined ? skipToken : itemOptions.queryFn,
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
				name: panelState(itemQuery, ({ item }) => ({
					status: "ready" as const,
					name: refText(item.reference, "placed"),
					reference: item.reference,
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
				name: panelState(feedbackQuery, (feedback) => ({
					status: "ready" as const,
					name: `${feedback.person === null ? "Feedback" : `Feedback for ${developerLabel(feedback.person)}`} · ${formatDayTime(feedback.createdAt, new Date(nowMs))}`,
				})),
				trace,
			};
		}
		case "practice": {
			return {
				selection,
				picked,
				name: panelState(practicesQuery, (practices) => {
					const practice = practices.find((entry) => entry.slug === selection.practiceSlug);
					return {
						status: "ready" as const,
						name: practice?.currentVersion.name ?? selection.practiceSlug,
					};
				}),
				trace,
			};
		}
	}
}
