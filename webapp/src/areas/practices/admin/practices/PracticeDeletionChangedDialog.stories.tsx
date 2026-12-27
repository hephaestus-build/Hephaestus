import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import { PracticeDeletionChangedDialog } from "./PracticeDeletionChangedDialog";

const meta = preview.meta({
	component: PracticeDeletionChangedDialog,
	parameters: { docs: modalDocs },
	tags: ["autodocs"],
	args: { subject: "practice", onClose: fn() },
});

export const PracticeChanged = meta.story({
	play: async ({ args }) => {
		const dialog = within(
			await screen.findByRole("alertdialog", { name: "This practice changed" }),
		);
		await expect(dialog.getAllByRole("button")).toHaveLength(1);
		await userEvent.click(dialog.getByRole("button", { name: "Close" }));
		await expect(args.onClose).toHaveBeenCalledOnce();
	},
});

export const GroupChanged = meta.story({ args: { subject: "group" } });
export const DraftChanged = meta.story({ args: { subject: "draft" } });
