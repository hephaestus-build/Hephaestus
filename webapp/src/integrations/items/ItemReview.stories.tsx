import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { minutesBefore } from "@/stories/story-clock";
import { ItemReview } from "./ItemReview";
import { openPull } from "./token-fixtures";

const summary = { counts: { NOT_MET: 1, MET: 1 }, recordedAt: minutesBefore(18) };
const meta = preview.meta({
	component: ItemReview,
	args: { reference: openPull, level: 2, review: summary },
	render: (args) => (
		<div className="max-w-72">
			<ItemReview {...args} />
		</div>
	),
});

export const WithResults = meta.story({
	args: {
		review: {
			...summary,
			link: <a href="#review" />,
			results: [
				{ resultId: "1", practiceName: "Describe the change", outcome: "MET" },
				{
					resultId: "2",
					practiceName: "Test the reported problem",
					outcome: "NOT_MET",
					explanation: "Reload the map and check that the stop stays on the route.",
				},
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		const open = canvas.getByText("Test the reported problem");
		const met = canvas.getByRole("button", { name: "1 practice met" });
		await expect(open).toAppearBefore(met);
		await expect(canvas.queryByText("Describe the change")).toBeNull();
		await userEvent.click(met);
		await expect(await canvas.findByText("Describe the change")).toBeVisible();
	},
});

export const CountsOnly = meta.story({
	args: { review: { ...summary, reviewedPerson: { id: "7", displayName: "Sam Rivera" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Review of Sam Rivera/u)).toBeVisible();
		await expect(
			canvas.getByRole("list", { name: "Practice results in this review" }),
		).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
