import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { FINAL_PROJECT } from "./fixtures";
import { toPlanForm } from "./plan-form";
import { PlanDraftForm, type PlanDraftFormProps } from "./PlanDraftForm";

function EditedForm(args: PlanDraftFormProps) {
	const [form, setForm] = useState(args.form);
	return (
		<PlanDraftForm
			{...args}
			form={form}
			onEdit={(change) => {
				args.onEdit(change);
				setForm(change);
			}}
		/>
	);
}

const meta = preview.meta({
	component: PlanDraftForm,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		id: "plan",
		form: toPlanForm(FINAL_PROJECT),
		problems: new Map(),
		changed: false,
		changedElsewhere: false,
		pending: false,
		disabled: false,
		onEdit: fn(),
		onSave: fn(),
		onDiscard: fn(),
	},
	render: (args) => <EditedForm {...args} />,
});

/** Milestones and moments of both kinds. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("group", { name: /^Milestone \d/u })).toHaveLength(3);
		await expect(canvas.getAllByRole("group", { name: /^Moment \d/u })).toHaveLength(3);
	},
});

/** A removed milestone leaves the moments around it without one, and focus stays near. */
export const RemoveAMilestone = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove milestone 1" }));
		await expect(canvas.getByRole("button", { name: "Add milestone" })).toHaveFocus();
		await expect(canvas.getAllByRole("combobox", { name: "Milestone" })[0]).toHaveTextContent(
			"Choose a milestone",
		);
	},
});

/** The save is on its way. */
export const Saving = meta.story({ args: { changed: true, pending: true } });

/** The save did not go through, and what was typed is still in the form. */
export const SaveFailed = meta.story({
	args: { changed: true, saveError: { status: 500 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not save the draft")).toBeVisible();
	},
});
