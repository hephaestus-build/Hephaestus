import { describe, expect, it } from "vitest";

import {
	AccountStatusSchema,
	FeedbackCopyKindSchema,
	IntegrationKindSchema,
	ReviewKindSchema,
	ReviewOriginSchema,
	ReviewRequestReasonSchema,
	ReviewStatusSchema,
	ReviewStopReasonSchema,
} from "@/api/schemas.gen";
import { ACCOUNT_STATUS_LABELS } from "@/components/patterns/access/account-status";
import { FEEDBACK_COPY_KIND_DEFS, KIND_NOUNS } from "@/domain/feedback/feedback-copy-defs";
import { adapters } from "@/domain/integrations/registry";
import { ITEM_EVENT_REASON_SENTENCES } from "@/domain/learning/item-event-defs";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";
import {
	OWN_REVIEW_STATUS_DEFS,
	PARTIAL_REVIEW_SCOPE,
	REVIEW_STATUS_DEFS,
	REVIEW_STOP_REASON_SENTENCES,
} from "@/domain/reviews/review-status-defs";

/**
 * The API types an open enum as a plain string, so the compiler no longer holds a registry to every
 * value. This test does: each registry, and each other map that must name every value, names exactly
 * the values that the spec lists as `examples`. A map that names only some values on purpose is not
 * here.
 */
const REGISTRIES: [
	name: string,
	keys: readonly string[],
	schema: { examples: readonly string[] },
][] = [
	["account status", Object.keys(ACCOUNT_STATUS_LABELS), AccountStatusSchema],
	["feedback copy kind", Object.keys(FEEDBACK_COPY_KIND_DEFS), FeedbackCopyKindSchema],
	["integration kind", adapters.map(({ provider }) => provider), IntegrationKindSchema],
	["review kind", Object.keys(PARTIAL_REVIEW_SCOPE), ReviewKindSchema],
	["review origin", Object.keys(REVIEW_ORIGIN_DEFS), ReviewOriginSchema],
	["review request reason", Object.keys(ITEM_EVENT_REASON_SENTENCES), ReviewRequestReasonSchema],
	["review status", Object.keys(REVIEW_STATUS_DEFS), ReviewStatusSchema],
	["own review status", Object.keys(OWN_REVIEW_STATUS_DEFS), ReviewStatusSchema],
	["review stop reason", Object.keys(REVIEW_STOP_REASON_SENTENCES), ReviewStopReasonSchema],
	["feedback copy kind noun", Object.keys(KIND_NOUNS), FeedbackCopyKindSchema],
];

describe("open enum registries", () => {
	it("names Figma", () => {
		expect(adapters.find(({ provider }) => provider === "FIGMA")?.name).toBe("Figma");
	});

	it.each(REGISTRIES)("the %s words name every value that the API lists", (_name, keys, schema) => {
		expect([...keys].sort()).toStrictEqual([...schema.examples].sort());
	});
});
