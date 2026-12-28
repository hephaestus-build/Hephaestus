import { expect } from "storybook/test";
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
		results:
			day === 1
				? [{ ...result, outcome: "MET", problems: [] }]
				: [
						{ ...result, outcome: "NOT_MET" },
						{
							...result,
							id: id.replace(/^0/u, "2"),
							practiceSlug: "verify",
							practiceName: "Explain how to check the change",
							outcome: "COULD_NOT_DETERMINE",
							problems: [],
						},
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
		await expect(canvas.getByRole("row", { name: /Test the timeout/u })).toHaveTextContent(
			/Not met\s*to\s*Met/u,
		);
		await expect(result).toHaveAttribute(
			"href",
			expect.stringContaining("result=10000000-0000-4000-8000-000000000001"),
		);
		await expect(canvas.getAllByRole("link", { name: /^Not met Test the timeout/u })).toHaveLength(
			2,
		);
		await expect(canvas.getByText("Not reviewed this time")).toBeVisible();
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
