import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { detailResult } from "@/stories/practice-detail-story-mock-data";
import { PracticeReviewPair } from "./PracticeReviewPair";

const first = {
	...detailResult,
	practiceVersionId: "4",
	practiceVersionNumber: 1,
	markedIncorrectAt: null,
};
const second = {
	...first,
	id: "second",
	recordedAt: new Date("2026-10-10T12:00:00Z"),
	outcome: "MET" as const,
};
const meta = preview.meta({
	component: PracticeReviewPair,
	parameters: { layout: "padded" },
	args: { first, second, openReview: (result) => <a href={`#${result.id}`}>Open review</a> },
});

export const SameWork = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Same work" })).toBeVisible();
	},
});
export const DifferentWork = meta.story({
	args: { second: { ...second, item: { ...second.item, id: "different", label: "#114" } } },
});
export const DifferentCriteria = meta.story({
	args: { second: { ...second, practiceVersionId: "5" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Cannot compare these reviews" }),
		).toBeVisible();
		await expect(canvas.queryByText(first.summary ?? "Observation")).not.toBeInTheDocument();
	},
});

export const ChosenNewestFirst = meta.story({
	args: { first: second, second: { ...first, recordedAt: new Date("2026-10-07T12:00:00Z") } },
	play: async ({ canvas }) => {
		const [earlier, later] = canvas.getAllByRole("link", { name: "Open review" });
		await expect(earlier).toHaveAttribute("href", `#${first.id}`);
		await expect(later).toHaveAttribute("href", "#second");
	},
});
