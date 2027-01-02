import type {
	FeedbackDestinationCount,
	ReasonCount,
	ReviewOverviewFeedbackCounts,
} from "@/api/types.gen";
import {
	isKnownValue,
	type StatusDef,
	statusValues,
} from "@/components/patterns/status/status-def";
import {
	type FeedbackDestination,
	REVIEW_FEEDBACK_DESTINATION_DEFS,
} from "@/domain/feedback/feedback-destination-defs";
import { toolByProvider } from "@/domain/integrations/tools";
import { DELIVERY_STATE_DEFS } from "@/modules/mentoring/conversations/delivery-state-defs";
import { destinationDef } from "@/modules/mentoring/conversations/feedback-destination";
import {
	WITHHOLDING_FAMILY_DEFS,
	WITHHOLDING_REASON_DEFS,
	type WithholdingReason,
	withholdingFamily,
} from "@/modules/mentoring/conversations/feedback/delivery/withholding-defs";

import {
	type OutcomeScope,
	type ReviewListTarget,
	scopeSearch,
} from "@/modules/reviews/history/shared/review-list-target";

/**
 * The delivery states the Feedback tile counts as delivered. Feedback of which only some copies
 * posted is failed or unconfirmed, so the table counts it in its own Partly delivered row.
 */
export const DELIVERED_STATES = ["DELIVERED"] as const;

/** The delivered feedback by where it appeared, and the partly delivered feedback of the range. */
export interface DeliveredCounts {
	byDestination: readonly FeedbackDestinationCount[];
	partlyDelivered: number | null;
}

export interface BreakdownRow {
	key: string;
	def: StatusDef;
	/** `null` where the server withholds the count. */
	count: number | null;
	target?: ReviewListTarget;
}

/** A row opens the list only where the list's filters select exactly what the row counts. */
function deliveredTarget(
	destination: FeedbackDestination,
	tool: string | null,
	scope: OutcomeScope,
): Pick<BreakdownRow, "target"> {
	if (
		!isKnownValue(REVIEW_FEEDBACK_DESTINATION_DEFS, destination) ||
		(destination === "ON_WORK" && (tool === null || !toolByProvider.has(tool)))
	) {
		return {};
	}
	return {
		target: {
			list: "feedback",
			search: {
				...scopeSearch(scope),
				state: [...DELIVERED_STATES],
				destination: [destination],
				...(tool === null ? {} : { tool }),
			},
		},
	};
}

function isWithholdingReason(reason: string): reason is WithholdingReason {
	return Object.hasOwn(WITHHOLDING_REASON_DEFS, reason);
}

export function deliveredByDestination(
	counts: DeliveredCounts,
	scope: OutcomeScope,
): BreakdownRow[] {
	const delivered = counts.byDestination
		.filter(({ count }) => count > 0)
		.map(({ destination, tool, count }): BreakdownRow => ({
			key: tool ?? destination,
			def: destinationDef(destination, tool),
			count,
			...deliveredTarget(destination, tool, scope),
		}));
	if (counts.partlyDelivered === 0) {
		return delivered;
	}
	return [
		...delivered,
		{
			key: "PARTLY_DELIVERED",
			def: {
				...DELIVERY_STATE_DEFS.UNCONFIRMED,
				label: "Partly delivered",
				description:
					"Part of this feedback appeared on the work. Another part failed or is not confirmed.",
			},
			count: counts.partlyDelivered,
			...(counts.partlyDelivered === null
				? {}
				: {
						target: { list: "feedback", search: { ...scopeSearch(scope), partlyDelivered: true } },
					}),
		},
	];
}

export function withheldByReason(
	reasons: readonly ReasonCount[],
	feedback: Pick<ReviewOverviewFeedbackCounts, "rejected">,
	scope: OutcomeScope,
): BreakdownRow[] {
	const range = scopeSearch(scope);
	const families = statusValues(WITHHOLDING_FAMILY_DEFS).map((family): BreakdownRow => ({
		key: family,
		def: WITHHOLDING_FAMILY_DEFS[family],
		count: reasons
			.filter(
				(entry) => isWithholdingReason(entry.reason) && withholdingFamily(entry.reason) === family,
			)
			.reduce((sum, entry) => sum + entry.count, 0),
		target: {
			list: "feedback",
			search: { ...range, state: ["WITHHELD"], withheldFamily: [family] },
		},
	}));
	const rows: BreakdownRow[] = [
		...families,
		{
			key: "REJECTED",
			def: DELIVERY_STATE_DEFS.REJECTED,
			count: feedback.rejected,
			target: { list: "feedback", search: { ...range, state: ["REJECTED"] } },
		},
		{
			key: "UNKNOWN",
			def: { ...DELIVERY_STATE_DEFS.WITHHELD, label: "Reason not recorded" },
			// From the reasons read itself, so it never disagrees with the reason rows above it.
			count: reasons
				.filter((entry) => !isWithholdingReason(entry.reason))
				.reduce((sum, entry) => sum + entry.count, 0),
		},
	];
	return rows.filter((row) => row.count === null || row.count > 0);
}
