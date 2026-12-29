import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoOverflowingElement } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { PracticeReviewedByEditor } from "./PracticeReviewedByEditor";
import { PEOPLE_REASON_HINT, type ReviewedByDraft } from "./reviewed-by";

const hephaestus: ReviewedByDraft = {
	by: "HEPHAESTUS",
	humanReason: { description: "" },
	limits: [
		{
			rowId: "a",
			description: "Repository evidence does not establish behavior in a deployed runtime.",
		},
	],
};

const meta = preview.meta({
	component: PracticeReviewedByEditor,
	args: { value: hephaestus, kept: [], onChange: fn() },
	parameters: { layout: "padded" },
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<PracticeReviewedByEditor
					{...args}
					value={value}
					onChange={(next) => {
						args.onChange(next);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const Hephaestus = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: /^Hephaestus/u })).toBeChecked();
		await expect(
			canvas.getByDisplayValue(
				"Repository evidence does not establish behavior in a deployed runtime.",
			),
		).toBeVisible();
	},
});

export const People = meta.story({
	args: {
		value: {
			...hephaestus,
			by: "PEOPLE",
			humanReason: { description: "The trade-off was agreed in a meeting no review can read." },
		},
	},
	play: async ({ canvas }) => {
		const reason = canvas.getByRole("textbox", { name: /Why do people review it/u });
		await expect(reason).toHaveValue("The trade-off was agreed in a meeting no review can read.");
		await expect(reason).toHaveAccessibleDescription(PEOPLE_REASON_HINT);
		await expect(canvas.queryByRole("button", { name: "Add limit" })).toBeNull();
	},
});

export const Nobody = meta.story({
	args: { value: { ...hephaestus, by: "NOBODY" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This practice offers guidance without automated review."),
		).toBeVisible();
	},
});

export const SwitchingSaysWhatIsKept = meta.story({
	args: {
		value: { ...hephaestus, by: "NOBODY" },
		kept: ["the read sources", "the repository review settings"],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Hephaestus keeps the read sources and the repository review settings unused while it does not review this practice. Choose Hephaestus again to use them.",
			),
		).toBeVisible();
	},
});

export const TheReasonSurvivesADetour = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /^People/u }));
		await userEvent.click(canvas.getByRole("textbox", { name: /Why do people review it/u }));
		await userEvent.paste("Decided in a meeting.");
		await userEvent.click(canvas.getByRole("radio", { name: /^Nobody/u }));
		await userEvent.click(canvas.getByRole("radio", { name: /^People/u }));
		await expect(canvas.getByRole("textbox", { name: /Why do people review it/u })).toHaveValue(
			"Decided in a meeting.",
		);
	},
});

export const EditingLimitsKeepsFocus = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add limit" }));
		const added = canvas.getByRole("textbox", { name: "Description for limit 2" });
		await waitFor(async () => expect(added).toHaveFocus());
		await userEvent.click(added);
		await userEvent.paste("A stable limit");
		await userEvent.click(canvas.getByRole("button", { name: "Remove limit 2" }));
		await waitFor(async () =>
			expect(canvas.getByRole("textbox", { name: "Description for limit 1" })).toHaveFocus(),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Remove limit 1" }));
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Add limit" })).toHaveFocus(),
		);
	},
});

export const RemoveMiddleLimit = meta.story({
	args: {
		value: {
			...hephaestus,
			limits: [
				{ rowId: "0", description: "First" },
				{ rowId: "1", description: "Middle" },
				{ rowId: "2", description: "Last" },
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		const last = canvas.getByDisplayValue("Last");
		await userEvent.click(canvas.getByRole("button", { name: "Remove limit 2" }));
		await expect(canvas.queryByDisplayValue("Middle")).toBeNull();
		await expect(canvas.getByDisplayValue("Last")).toBe(last);
		await expect(last).toHaveFocus();
		await expect(last).toHaveAccessibleName("Description for limit 2");
	},
});

export const Invalid = meta.story({
	args: {
		value: { ...hephaestus, by: "PEOPLE" },
		error: "Say why people review this practice, in at most 500 characters.",
		errorFocusId: "practice-human-reason",
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(String(args.error));
		await expect(
			canvas.getByRole("textbox", { name: /Why do people review it/u }),
		).toHaveAccessibleDescription(/Say why people review this practice/u);
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: /^People/u })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
