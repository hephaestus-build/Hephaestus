import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { beforeEach, describe, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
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
	beforeEach(() => {
		server.use(
			http.get("*/workspaces/acme/practices/:practiceSlug/guidance", ({ params }) =>
				HttpResponse.json({ ...bundledGuidance, practiceSlug: params.practiceSlug }),
			),
		);
	});

	it("finds the open practice, its group's practices and its guidance", async () => {
		const { result } = renderDetail({ groupSlug: "packaging", practiceSlug: "scope-one-concern" });

		expect(result.current.practice?.slug).toBe("scope-one-concern");
		expect(result.current.practices.map((practice) => practice.slug)).toStrictEqual([
			"scope-one-concern",
		]);
		await waitFor(() =>
			expect(result.current.guidance).toMatchObject({
				status: "ready",
				practiceSlug: "scope-one-concern",
			}),
		);
	});

	it("finds a practice in no group when its level opens on its own", async () => {
		const { result } = renderDetail({ practiceSlug: "write-tests" });

		expect(result.current.practice?.slug).toBe("write-tests");
		expect(result.current.practices).toStrictEqual([]);
		await waitFor(() =>
			expect(result.current.guidance).toMatchObject({
				status: "ready",
				practiceSlug: "write-tests",
			}),
		);
	});
});
