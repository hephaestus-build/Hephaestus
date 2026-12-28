import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { ownPlanWith, OWN_PLAN } from "./fixtures";
import { MoveMilestoneDialog } from "./MoveMilestoneDialog";
import { milestonesOf } from "./own-plan";

const [firstDemo] = milestonesOf(OWN_PLAN);
const [movedDemo] = milestonesOf(ownPlanWith({ daysLater: 3, date: "2027-01-25" }));

const meta = preview.meta({
	component: MoveMilestoneDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<MoveMilestoneDialog {...args} milestone={open ? args.milestone : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: {
		milestone: firstDemo ?? null,
		pending: false,
		onSave: fn(),
		onClose: fn(),
	},
});

const dialog = async () => within(await screen.findByRole("dialog"));

/** The dialog says the new date before the person saves it. */
export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const form = await dialog();
		await userEvent.type(form.getByRole("textbox", { name: "Days later than the plan" }), "3");
		await expect(form.getByText(/Your date will be 25 January 2027\./u)).toBeVisible();
		await userEvent.click(form.getByRole("button", { name: "Move milestone" }));
		await expect(args.onSave).toHaveBeenCalledWith(3);
	},
});

export const AlreadyMoved = meta.story({
	args: { milestone: movedDemo ?? null },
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
		await userEvent.click(form.getByRole("button", { name: "Move milestone" }));
		await expect(form.getByText("Enter a whole number of days from 1 to 365.")).toBeVisible();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const Refused = meta.story({
	args: { milestone: movedDemo ?? null, error: { status: 500 } },
});

export const Saving = meta.story({ args: { milestone: movedDemo ?? null, pending: true } });
