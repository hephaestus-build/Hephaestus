import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook } from "@testing-library/react";
import type { ReactNode } from "react";
import { describe, expect, it } from "vitest";

import { practiceStandingOf } from "@/stories/practice-profile-story-mock-data";

import { usePracticeGroupDetail } from "./use-practice-group-detail";

/** A practice the workspace files in a group, and one it files in none. */
const standing = (slug: string, groupSlug: string | null = null) =>
	practiceStandingOf({ name: slug, slug, groupSlug, standing: "NOT_OBSERVED" });

const practiceStandings = [standing("scope-one-concern", "packaging"), standing("write-tests")];

function renderDetail(selection: { groupSlug?: string; practiceSlug?: string }) {
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	return renderHook(
		() =>
			usePracticeGroupDetail({
				workspaceSlug: "acme",
				...selection,
				practiceStandings,
				reviewedPractices: [],
			}),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
}

describe("usePracticeGroupDetail", () => {
	it("finds the open practice and its group's practices", () => {
		const { result } = renderDetail({ groupSlug: "packaging", practiceSlug: "scope-one-concern" });

		expect(result.current.practice?.slug).toBe("scope-one-concern");
		expect(result.current.practices.map((practice) => practice.slug)).toStrictEqual([
			"scope-one-concern",
		]);
	});

	it("finds a practice in no group when its level opens on its own", () => {
		const { result } = renderDetail({ practiceSlug: "write-tests" });

		expect(result.current.practice?.slug).toBe("write-tests");
		expect(result.current.practices).toStrictEqual([]);
	});
});
