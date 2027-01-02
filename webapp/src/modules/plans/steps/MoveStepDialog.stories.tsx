import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { MoveStepDialog } from "./MoveStepDialog";
import { stepsOf } from "./own-program";
import { ownProgramWith, OWN_PROGRAM } from "./own-program-examples";

const [firstDemo] = stepsOf(OWN_PROGRAM);
const [movedDemo] = stepsOf(ownProgramWith({ daysLater: 3, dueOn: "2027-01-25" }));

const meta = preview.meta({
	component: MoveStepDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<MoveStepDialog {...args} step={open ? args.step : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: {
		step: firstDemo ?? null,
		pending: false,
		onSave: fn(),
		onClose: fn(),
	},
});

const dialog = async () => within(await screen.findByRole("dialog"));

/** The dialog says the new due date before the person saves it. */
export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const form = await dialog();
		await userEvent.type(
			form.getByRole("textbox", { name: "Days after the original due date" }),
			"3",
		);
		await expect(form.getByText(/Your due date will be 25 January 2027\./u)).toBeVisible();
		await userEvent.click(form.getByRole("button", { name: "Move step" }));
		await expect(args.onSave).toHaveBeenCalledWith(3);
	},
});

export const AlreadyMoved = meta.story({
	args: { step: movedDemo ?? null },
	play: async () => {
		const form = await dialog();
		await expect(form.getByRole("textbox")).toHaveValue("3");
	},
});

/** The server takes 1 to 365 days, so the dialog says so before it asks. */
export const TooManyDays = meta.story({
	play: async ({ args, userEvent }) => {
		const form = await dialog();
		await userEvent.type(form.getByRole("textbox"), "400");
		await userEvent.click(form.getByRole("button", { name: "Move step" }));
		await expect(form.getByText("Enter a whole number of days from 1 to 365.")).toBeVisible();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const Refused = meta.story({
	args: { step: movedDemo ?? null, error: { status: 500 } },
});

export const Saving = meta.story({ args: { step: movedDemo ?? null, pending: true } });
