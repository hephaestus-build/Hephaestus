import { assert, describe, expect, it } from "vitest";
import { refText } from "@/domain/items/ladder";
import { articleRef, unavailable } from "@/domain/items/token-fixtures";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { exampleReference } from "@/stories/integrations/test-data";

import type { CheckList } from "@/api/types.gen";
import {
	detailCheck as detailRecord,
	detailReviews,
	listedResult,
} from "@/stories/practice-detail-story-mock-data";

import {
	changedCheckFilter,
	filterChecks,
	hasCheckFilter,
	hasOwnCheckFilter,
	matchesCheck,
	checkLinkFilter,
	openOnArrival,
	shownChecks,
} from "./check-filter";

const ids = (reviews: ReturnType<typeof shownChecks>) =>
	reviews.flatMap((review) => review.checks.map((result) => result.id));

const newest = detailReviews[0]?.checks[0];
const older = detailReviews[1]?.checks[0];
const detailCheck = listedResult(detailRecord);
if (newest === undefined || older === undefined) {
	throw new Error("The fixture feed needs two reviews with checks.");
}

describe("filterChecks", () => {
	it("keeps every check without a filter", () => {
		expect(ids(filterChecks(detailReviews, {}))).toStrictEqual(ids(detailReviews));
	});

	it("matches the work's label, such as a pull request number", () => {
		expect(
			ids(filterChecks(detailReviews, { query: refText(older.item.reference, "short") })),
		).toStrictEqual([older.id]);
	});

	it("finds the document by tool or host only while its reference is visible", () => {
		const item = { id: "4375", kind: articleRef.kind, reference: articleRef };
		const result = { ...detailCheck, item };
		const hidden = { ...result, item: { ...item, reference: unavailable } };
		for (const query of ["quillroom", "seminar.example.org"]) {
			expect(matchesCheck(result, { query })).toBe(true);
			expect(matchesCheck(hidden, { query })).toBe(false);
		}
	});

	it("matches the check's words without case", () => {
		assert(older.summary !== undefined);
		const words = older.summary.slice(2, 20).toUpperCase();
		expect(ids(filterChecks(detailReviews, { query: words }))).toContain(older.id);
	});

	it("narrows by outcome", () => {
		const kept = filterChecks(detailReviews, { outcome: ["MET"] }).flatMap(
			(review) => review.checks,
		);
		expect(kept.length).toBeGreaterThan(0);
		expect(kept.every((result) => result.outcome === "MET")).toBe(true);
	});

	it("drops a review left with no check", () => {
		expect(filterChecks(detailReviews, { query: "nothing matches this" })).toStrictEqual([]);
	});
});

describe("a link to one check", () => {
	it("sets the text to its work, narrows to that work by id and names it", () => {
		expect(checkLinkFilter(detailCheck)).toStrictEqual({
			query: refText(detailCheck.item.reference, "short"),
			checkId: detailCheck.id,
			workId: detailCheck.item.id,
		});
	});

	it("is let go of when the reader changes the text or the outcome", () => {
		const linked = checkLinkFilter(detailCheck);
		expect(changedCheckFilter(linked, { query: "#1" })).toStrictEqual({
			query: "#1",
			checkId: undefined,
			workId: undefined,
		});
		const byOutcome = changedCheckFilter(linked, { outcome: ["MET"] });
		expect(byOutcome.checkId).toBeUndefined();
		// The work stays: the search field still names it.
		expect(byOutcome.workId).toBe(detailCheck.item.id);
	});

	it("is kept when the reader changes only the timeframe", () => {
		const linked = checkLinkFilter(detailCheck);
		expect(changedCheckFilter(linked, { since: "7d" })).toStrictEqual({
			...linked,
			since: "7d",
		});
	});

	it("matches its work exactly, not every work whose label contains it", () => {
		const linked = checkLinkFilter(detailCheck);
		const { reference } = detailCheck.item;
		assert(isAvailableReference(reference));
		assert(reference.nativeLabel !== undefined);
		const sameNumberPlusOne: CheckList = {
			...detailCheck,
			id: "00000000-0000-4000-8000-00000000c731",
			item: {
				...detailCheck.item,
				id: "999999",
				reference: { ...reference, id: "999999", nativeLabel: `${reference.nativeLabel}0` },
			},
		};
		const sameLabelElsewhere: CheckList = {
			...detailCheck,
			id: "00000000-0000-4000-8000-00000000c732",
			item: {
				...detailCheck.item,
				id: "999998",
				reference: {
					...reference,
					id: "999998",
					place: exampleReference({
						id: "elsewhere",
						provider: "GITHUB",
						kind: "github.repository",
						path: "another/repository",
					}),
				},
			},
		};
		expect(matchesCheck(detailCheck, linked)).toBe(true);
		expect(matchesCheck(sameNumberPlusOne, linked)).toBe(false);
		expect(matchesCheck(sameLabelElsewhere, linked)).toBe(false);
		// The reader's own text still searches as text.
		expect(
			matchesCheck(sameNumberPlusOne, {
				query: refText(detailCheck.item.reference, "short"),
			}),
		).toBe(true);
	});

	it("does not count as a filter on its own", () => {
		expect(hasCheckFilter({ checkId: detailCheck.id })).toBe(false);
		expect(hasCheckFilter({ query: "  " })).toBe(false);
	});
});

describe("hasOwnCheckFilter", () => {
	it("leaves the timeframe to its own control", () => {
		expect(hasOwnCheckFilter({ since: "7d" })).toBe(false);
		expect(hasCheckFilter({ since: "7d" })).toBe(true);
		expect(hasOwnCheckFilter({ since: "7d", query: "#15" })).toBe(true);
		expect(hasOwnCheckFilter({ outcome: ["NOT_MET"] })).toBe(true);
		expect(hasOwnCheckFilter({ workId: "work-1" })).toBe(true);
		expect(hasOwnCheckFilter({ query: "  " })).toBe(false);
	});
});

describe("shownChecks", () => {
	it("adds the asked check in its place by time while its page is not loaded", () => {
		const loaded = detailReviews.slice(1);
		const shown = shownChecks(loaded, {}, newest);
		expect(ids(shown)[0]).toBe(newest.id);
		expect(ids(shown).filter((id) => id === newest.id)).toHaveLength(1);
	});

	it("keeps the asked check out when the filter does not match it", () => {
		const shown = shownChecks(detailReviews.slice(1), { outcome: ["MET"] }, newest);
		expect(newest.outcome).not.toBe("MET");
		expect(ids(shown)).not.toContain(newest.id);
	});

	it("never shows the asked check twice once its page is loaded", () => {
		const shown = shownChecks(detailReviews, {}, newest);
		expect(ids(shown).filter((id) => id === newest.id)).toHaveLength(1);
		expect(ids(shown)).toStrictEqual(ids(detailReviews));
	});
});

describe("openOnArrival", () => {
	it("opens the asked check and no other, even before it arrives", () => {
		expect(openOnArrival(detailReviews, older.id)).toBe(older.id);
		expect(openOnArrival([], older.id)).toBe(older.id);
	});

	it("opens the newest shown check otherwise", () => {
		expect(openOnArrival(detailReviews, undefined)).toBe(newest.id);
		expect(openOnArrival(detailReviews.slice(1), undefined)).toBe(older.id);
		expect(openOnArrival([], undefined)).toBeUndefined();
	});
});
