import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReview, NO, YES } from "@/stories/integrations/item-page-parts";
import { ItemReview } from "./ItemReview";
import { openPull } from "./token-fixtures";

const review = exampleReview([
	{ checkId: "1", question: "Does the description say what changed?", ...YES },
	{
		checkId: "2",
		question: "Is the reported problem tested?",
		...NO,
		explanation: "Reload the map and check that the stop stays on the route.",
	},
]);
const meta = preview.meta({
	component: ItemReview,
	args: { reference: openPull, level: 2, review },
	render: (args) => (
		<div className="max-w-72">
			<ItemReview {...args} />
		</div>
	),
});

export const WithResults = meta.story({
	play: async ({ canvas, userEvent }) => {
		const open = canvas.getByText("Is the reported problem tested?");
		const expected = canvas.getByRole("button", { name: "As expected: 1 answer" });
		await expect(open).toAppearBefore(expected);
		await expect(canvas.queryByText("Does the description say what changed?")).toBeNull();
		await userEvent.click(expected);
		await expect(await canvas.findByText("Does the description say what changed?")).toBeVisible();
	},
});

/** Each kind of answer. What needs a look comes first, and a number is never a judgement. */
export const EachKindOfAnswer = meta.story({
	args: {
		review: exampleReview([
			{
				checkId: "1",
				question: "How many review threads are open?",
				status: "ANSWERED",
				value: 1,
				total: 12,
				unit: "review threads",
			},
			{
				checkId: "2",
				question: "How clear is the description?",
				status: "ANSWERED",
				answer: "Names the change, not the reason",
				interpretation: "PARTLY_MET",
			},
			{
				checkId: "3",
				question: "Does the change keep old addresses working?",
				status: "INCONCLUSIVE",
				inconclusiveReason: "NOT_ENOUGH_EVIDENCE",
			},
			{ checkId: "4", question: "Is the migration tested?", status: "NOT_APPLICABLE" },
		]),
	},
	play: async ({ canvas }) => {
		const checks = within(canvas.getByRole("list", { name: "Checks" }));
		await expect(checks.getByText("Names the change, not the reason")).toAppearBefore(
			checks.getByText("Review threads: 1 of 12"),
		);
		await expect(checks.getByText("Could not determine")).toBeVisible();
		await expect(checks.getByText("There was not enough evidence to answer.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Does not apply: 1 Check" })).toBeVisible();
	},
});

export const CountsOnly = meta.story({
	args: {
		review: {
			...review,
			checks: undefined,
			link: undefined,
			reviewedPerson: { id: "7", displayName: "Sam Rivera" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Review of Sam Rivera/u)).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Answers in this review" })).toHaveTextContent(
			/1 not met.*1 met/u,
		);
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
