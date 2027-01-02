import { renderHook } from "@testing-library/react";
import { expect, it } from "vitest";

import { practiceStandingOf } from "@/stories/practice-profile-story-mock-data";

import { usePracticeGroupDetail } from "./use-practice-group-detail";

/** A practice the workspace files in a group, and one it files in none. */
const standing = (slug: string, groupSlug: string | null = null) =>
	practiceStandingOf({ name: slug, slug, groupSlug, standing: "NOT_OBSERVED" });

const practiceStandings = [standing("scope-one-concern", "packaging"), standing("write-tests")];

function detailOf(selection: { groupSlug?: string; practiceSlug?: string }) {
	return renderHook(() =>
		usePracticeGroupDetail({
			...selection,
			practiceStandings,
			reviewedPractices: [],
			guidance: { status: "loading" },
		}),
	).result.current;
}

it("finds the open practice and its group's practices", () => {
	const detail = detailOf({ groupSlug: "packaging", practiceSlug: "scope-one-concern" });

	expect(detail.practice?.slug).toBe("scope-one-concern");
	expect(detail.practices.map((practice) => practice.slug)).toStrictEqual(["scope-one-concern"]);
});

it("finds a practice in no group when its level opens on its own", () => {
	const detail = detailOf({ practiceSlug: "write-tests" });

	expect(detail.practice?.slug).toBe("write-tests");
	expect(detail.practices).toStrictEqual([]);
});
