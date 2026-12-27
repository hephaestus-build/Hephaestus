import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import { WAYFINDING } from "./fixtures";
import { RevokeTeamProjectJoinLinkDialog } from "./RevokeTeamProjectJoinLinkDialog";

const meta = preview.meta({
	component: RevokeTeamProjectJoinLinkDialog,
	parameters: { docs: modalDocs },
	tags: ["autodocs"],
	args: { team: WAYFINDING, onConfirm: fn(), onClose: fn() },
});

/** The confirmation says that the link stops at once and that members stay. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Revoke the join link for Team Wayfinding?",
		});
		await expect(dialog).toHaveTextContent(/stops working at once/u);
		await expect(dialog).toHaveTextContent(/stay members/u);
		await userEvent.click(screen.getByRole("button", { name: "Revoke link" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(WAYFINDING);
	},
});

export const Closed = meta.story({
	args: { team: null },
	play: async () => {
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});
