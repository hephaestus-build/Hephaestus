import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { WAYFINDING } from "./fixtures";
import { RevokeTeamProjectJoinLinkDialog } from "./RevokeTeamProjectJoinLinkDialog";

const meta = preview.meta({
	component: RevokeTeamProjectJoinLinkDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<RevokeTeamProjectJoinLinkDialog
					{...args}
					team={open ? args.team : null}
					onClose={onClose}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: { team: WAYFINDING, onConfirm: fn(), onClose: fn() },
});

/** The confirmation says that the link stops at once and that members stay. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Revoke the join link for Team Wayfinding?",
		});
		await expect(dialog).toHaveTextContent(/stops working immediately/u);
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
