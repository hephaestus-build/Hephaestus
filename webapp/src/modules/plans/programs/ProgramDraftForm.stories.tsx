import { useState } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { FINAL_PROJECT } from "./program-examples";
import { toProgramForm } from "./program-form";
import { ProgramDraftForm, type ProgramDraftFormProps } from "./ProgramDraftForm";

function EditedForm(args: ProgramDraftFormProps) {
	const [form, setForm] = useState(args.form);
	return (
		<ProgramDraftForm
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
	component: ProgramDraftForm,
	parameters: { layout: "padded" },
	args: {
		id: "program",
		form: toProgramForm(FINAL_PROJECT),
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

/** Steps and moments of both kinds. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("group", { name: /^Step \d/u })).toHaveLength(3);
		await expect(canvas.getAllByRole("group", { name: /^Moment \d/u })).toHaveLength(3);
	},
});

/** A removed step leaves the moments around it without one, and focus stays near. */
export const RemoveAStep = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove step 1" }));
		await expect(canvas.getByRole("button", { name: "Add step" })).toHaveFocus();
		await expect(canvas.getAllByRole("combobox", { name: "Step" })[0]).toHaveTextContent(
			"Choose a step",
		);
	},
});

/** A time without its minute counts as missing, and the draft can still be saved. */
export const ClearATime = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const [time] = canvas.getAllByRole("group", { name: "Time" });
		if (time === undefined) {
			throw new Error("The program has no moment with a time");
		}
		const minute = within(time).getByRole("spinbutton", { name: "minute" });
		await userEvent.click(minute);
		await userEvent.keyboard("{Backspace}");
		await expect(minute).toHaveFocus();
		await expect(within(time).getByRole("spinbutton", { name: "hour" })).toHaveValue("09");
		await userEvent.keyboard("{Enter}");
		await expect(args.onSave).toHaveBeenCalledOnce();
		await userEvent.keyboard("45");
		await expect(minute).toHaveValue("45");
	},
});

/** A date with only some of its parts is not in the draft, and the field says so until it is complete or empty. */
export const HalfTypedDate = meta.story({
	args: { form: { ...toProgramForm(FINAL_PROJECT), startsOn: "" } },
	play: async ({ canvas, userEvent }) => {
		const day = within(canvas.getByRole("group", { name: "First day" }));
		const month = day.getByRole("spinbutton", { name: "month" });
		await userEvent.click(month);
		await userEvent.keyboard("01");
		await expect(canvas.queryByText(/This date is not complete/u)).toBeNull();
		await userEvent.click(canvas.getByRole("textbox", { name: "Name" }));
		await expect(
			canvas.getByRole("group", {
				name: "First day",
				description: "This date is not complete, so the draft does not have it.",
			}),
		).toBeVisible();
		await userEvent.click(month);
		await userEvent.keyboard("{Backspace}");
		await userEvent.click(canvas.getByRole("textbox", { name: "Name" }));
		await expect(canvas.queryByText(/This date is not complete/u)).toBeNull();
	},
});

/** The problem of a time describes its whole group. */
export const TimeProblem = meta.story({
	args: { problems: new Map([["moments.start-of-the-week.time", "Say at what time."]]) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("group", { name: "Time", description: "Say at what time." }),
		).toBeVisible();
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
