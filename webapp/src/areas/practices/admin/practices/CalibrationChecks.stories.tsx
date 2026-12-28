import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ITEM_KIND } from "@/lib/item-kinds";
import { CalibrationChecks } from "./CalibrationChecks";

const name = "State how to verify the change";
const meta = preview.meta({
	component: CalibrationChecks,
	parameters: { layout: "padded" },
	args: {
		rows: [
			{
				id: "214",
				name,
				kind: ITEM_KIND.pullRequest,
				counts: {
					practiceSlug: "verify",
					practiceName: name,
					group: null,
					feedback: null,
					resultsMarkedIncorrect: 1,
					results: { met: 7, notMet: 2, doesNotApply: 0, couldNotDetermine: 12 },
				},
				activity: {
					practiceId: "214",
					weeks: [],
					answered: 7,
					disagree: 3,
					doesNotFit: 1,
					runs: [
						{
							practices: 1,
							total: 18,
							failed: 1,
							withheld: 2,
							timed: 18,
							medianSeconds: 19,
							costUsd: "0.18",
						},
						{
							practices: 3,
							total: 6,
							failed: 0,
							withheld: 0,
							timed: 6,
							medianSeconds: 43,
							costUsd: "1.50",
						},
					],
				},
				test: <a href="/w/orbit/practices/214/tests?startTest=true" />,
				versions: <a href="/w/orbit/practices/214/versions" />,
			},
		],
	},
});
export const SharedReview = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("12 could not determine")).toBeVisible();
		await expect(canvas.getByText("Shared by 3 practices")).toBeVisible();
		await expect(canvas.getByText("$1.50")).toBeVisible();
		await expect(canvas.getByText("3 of 7 disagree")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Test workflow" })).toHaveAttribute(
			"href",
			"/w/orbit/practices/214/tests?startTest=true",
		);
	},
});
export const Empty = meta.story({ args: { rows: [] } });

export const Phone = meta.story({ globals: { viewport: { value: "phone390" } } });
export const NoReviews = meta.story({
	args: {
		rows: [
			{
				id: "214",
				name,
				kind: ITEM_KIND.pullRequest,
				test: <a href="/w/orbit/practices/214/tests?startTest=true" />,
				versions: <a href="/w/orbit/practices/214/versions" />,
			},
		],
	},
});
