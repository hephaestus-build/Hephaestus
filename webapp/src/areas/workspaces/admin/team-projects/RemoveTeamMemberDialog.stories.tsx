import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { ALAN, WAYFINDING } from "./fixtures";
import { RemoveTeamMemberDialog } from "./RemoveTeamMemberDialog";

const meta = preview.meta({
	component: RemoveTeamMemberDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<RemoveTeamMemberDialog {...args} removal={open ? args.removal : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: { removal: { team: WAYFINDING, member: ALAN }, onConfirm: fn(), onClose: fn() },
});

/** The confirmation says what the removal ends at once, and that the team keeps the member's versions. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Remove Alan Turing from Team Wayfinding?",
		});
		await expect(dialog).toHaveTextContent(/at once/u);
		// It names members and changes access, so page tools cannot read or reach it.
		await expect(dialog).toHaveAttribute("data-agent-hidden");
		await expect(dialog).toHaveTextContent(/versions they sent stay with the team/u);
		await userEvent.click(screen.getByRole("button", { name: "Remove from team" }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ team: WAYFINDING, member: ALAN });
	},
});

export const Closed = meta.story({
	args: { removal: null },
	play: async () => {
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});
