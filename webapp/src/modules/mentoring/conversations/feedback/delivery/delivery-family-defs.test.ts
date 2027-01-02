import { assert, describe, expect, it } from "vitest";

import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { feedbackSlots } from "@/modules/mentoring/conversations/feedback/delivery/feedback-outcomes";
import type { ReviewListTarget } from "@/modules/reviews/history/shared/review-list-target";

import {
	type CountedDeliveryState,
	DELIVERY_STATE_DEFS,
	type DeliveryState,
} from "@/modules/mentoring/conversations/delivery-state-defs";
import { DELIVERY_FAMILY_DEFS, DELIVERY_FAMILY_STATES } from "./delivery-family-defs";

/** The delivery states a count's link filters the Feedback list to. */
function linkedStates(target: ReviewListTarget | undefined): readonly DeliveryState[] {
	assert(target?.list === "feedback", "A family's count opens the Feedback list");
	return target.search.state ?? [];
}

describe("delivery families", () => {
	// Awaiting approval is a stored state only: Approve first has ended, so no count carries it.
	it("partitions the counted delivery states: each is in exactly one family", () => {
		const grouped = Object.values(DELIVERY_FAMILY_STATES).flat();
		expect([...grouped].sort()).toStrictEqual(
			statusValues(DELIVERY_STATE_DEFS)
				.filter((state) => state !== "AWAITING_APPROVAL")
				.sort(),
		);
	});

	// A count holds unconfirmed feedback from every destination, so its words name none of them.
	it("describes unconfirmed feedback without naming a destination", () => {
		expect(DELIVERY_FAMILY_DEFS.UNCONFIRMED.description).not.toMatch(/conversation/iu);
	});

	it("gives every family its own icon", () => {
		const icons = statusValues(DELIVERY_FAMILY_DEFS).map(
			(family) => DELIVERY_FAMILY_DEFS[family].icon,
		);
		expect(new Set(icons).size).toBe(icons.length);
	});

	it("names each family in its first state's words, so a count reads like the rows it opens", () => {
		expect(
			statusValues(DELIVERY_FAMILY_DEFS).map((family) => DELIVERY_FAMILY_DEFS[family].label),
		).toStrictEqual([
			"Ready",
			"Delivered",
			"Delivery unconfirmed",
			"Withheld",
			"Failed to deliver",
		]);
	});

	/**
	 * Each state counts a different power of two, so a family's count names exactly the states it
	 * added up — and its link must filter to exactly those.
	 */
	it("counts every state once, and opens each family on exactly the states it counted", () => {
		const weight = {
			READY: 1,
			DELIVERED: 2,
			UNCONFIRMED: 4,
			WITHHELD: 8,
			REJECTED: 16,
			REPLACED: 32,
			FAILED: 64,
		} satisfies Record<CountedDeliveryState, number>;
		const slots = feedbackSlots(
			{
				ready: weight.READY,
				delivered: weight.DELIVERED,
				unconfirmed: weight.UNCONFIRMED,
				withheld: weight.WITHHELD,
				rejected: weight.REJECTED,
				replaced: weight.REPLACED,
				failed: weight.FAILED,
			},
			{ from: "2026-09-01", to: "2026-09-30" },
		);

		expect(slots.reduce((sum, { count }) => sum + count, 0)).toBe(127);
		expect(slots.map(({ key, count }) => [key, count])).toStrictEqual(
			slots.map(({ key, target }) => [
				key,
				linkedStates(target).reduce((sum, state) => sum + definitionFor(weight, state, 0), 0),
			]),
		);
	});
});
