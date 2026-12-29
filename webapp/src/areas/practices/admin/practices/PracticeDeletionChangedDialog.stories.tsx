import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { PracticeDeletionChangedDialog } from "./PracticeDeletionChangedDialog";

const meta = preview.meta({
	component: PracticeDeletionChangedDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) =>
				open ? <PracticeDeletionChangedDialog {...args} onClose={onClose} /> : null
			}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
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
