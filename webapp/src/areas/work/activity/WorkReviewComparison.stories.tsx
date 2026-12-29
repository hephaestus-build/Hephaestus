import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ProfileReview } from "@/api/types.gen";
import { detailResult, listedResult, reviewRef } from "@/stories/practice-detail-story-mock-data";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { WorkReviewComparison } from "./WorkReviewComparison";

function attempt(day: number): ProfileReview {
	const id = `00000000-0000-4000-8000-${String(day).padStart(12, "0")}`;
	const review = reviewRef(id, pullRequest(232), daysBefore(day));
	const result = {
		...listedResult(detailResult),
		item: review.item,
		reviewId: id,
		id: id.replace(/^0/u, "1"),
		practiceSlug: "tests",
		practiceName: "Test the timeout",
	};
	return {
		review,
		positionOnWork: 4 - day,
		totalOnWork: 3,
		feedback: [],
		results: [
			{
				...result,
				id: id.replace(/^0/u, "3"),
				practiceSlug: "why",
				practiceName: "Explain why the change matters",
				outcome: "MET",
				problems: [],
			},
			{
				...result,
				id: id.replace(/^0/u, "4"),
				practiceSlug: "cancel",
				practiceName: "Cancel outstanding requests",
				outcome: day === 1 ? "NOT_MET" : "MET",
				problems: [],
			},
			...(day === 1
				? [{ ...result, outcome: "MET" as const, problems: [] }]
				: [
						{ ...result, outcome: "NOT_MET" as const },
						{
							...result,
							id: id.replace(/^0/u, "2"),
							practiceSlug: "verify",
							practiceName: "Explain how to check the change",
							outcome: "COULD_NOT_DETERMINE" as const,
							problems: [],
						},
					]),
		],
	};
}
const meta = preview.meta({
	component: WorkReviewComparison,
	args: { workspaceSlug: "orbit", reviews: [attempt(3), attempt(1), attempt(2)] },
});
export const ByPractice = meta.story({
	play: async ({ canvas }) => {
		const result = canvas.getByRole("link", { name: /^Met Test the timeout/u });
		const row = within(canvas.getByRole("row", { name: /Test the timeout/u }));
		await expect(row.getByText("Now met")).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: /Most recent/u })).toBeVisible();
		await expect(canvas.getByText("Same outcome")).toBeVisible();
		await expect(canvas.getByText("Outcome changed")).toBeVisible();
		await expect(result).toHaveAttribute(
			"href",
			expect.stringContaining("result=10000000-0000-4000-8000-000000000001"),
		);
		await expect(canvas.getAllByRole("link", { name: /^Not met Test the timeout/u })).toHaveLength(
			2,
		);
		await expect(canvas.getByText("No result this time")).toBeVisible();
	},
});
export const OneReview = meta.story({
	args: { reviews: [attempt(1)] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});
export const Phone = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});

const latest = attempt(1);
export const SeveralResults = meta.story({
	args: {
		reviews: [
			{
				...latest,
				results: [
					...latest.results,
					...latest.results
						.filter((r) => r.practiceSlug === "tests")
						.map((r) => ({ ...r, id: "70000000-0000-4000-8000-000000000004" })),
				],
			},
			attempt(2),
		],
	},
	play: async ({ canvas }) => {
		const row = within(canvas.getByRole("row", { name: /Test the timeout/u }));
		await expect(row.getByText("Multiple results")).toBeVisible();
		await expect(row.getAllByRole("link", { name: /^Met Test the timeout/u })).toHaveLength(2);
	},
});
