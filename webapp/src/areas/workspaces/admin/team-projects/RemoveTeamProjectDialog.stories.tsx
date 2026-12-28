import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { EMPTY_TEAM, WAYFINDING } from "./fixtures";
import { RemoveTeamProjectDialog } from "./RemoveTeamProjectDialog";

const meta = preview.meta({
	component: RemoveTeamProjectDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<RemoveTeamProjectDialog {...args} team={open ? args.team : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: { team: WAYFINDING, onConfirm: fn(), onClose: fn() },
});

/** The confirmation says what ends at once, what is withdrawn, and that it cannot be undone. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", { name: "Remove Team Wayfinding?" });
		await expect(dialog).toHaveTextContent(/All 2 members lose access .* at once\./u);
		// It names members and changes access, so page tools cannot read or reach it.
		await expect(dialog).toHaveAttribute("data-agent-hidden");
		await expect(dialog).toHaveTextContent(
			/Every version the team sent is withdrawn, and its content is deleted\./u,
		);
		await expect(dialog).toHaveTextContent(/You cannot undo this\./u);
		await userEvent.click(screen.getByRole("button", { name: "Remove team project" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(WAYFINDING);
	},
});

/** A team with no members: the confirmation says no one loses access, and still that it cannot be undone (review of #5476). */
export const NoMembers = meta.story({
	args: { team: EMPTY_TEAM },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Remove Team Canteen?" });
		await expect(dialog).toHaveTextContent(/The team has no members, so no one loses access\./u);
		await expect(dialog).not.toHaveTextContent(/0 members/u);
		await expect(dialog).toHaveTextContent(/You cannot undo this\./u);
	},
});

/** A team with one member names that one member. */
export const OneMember = meta.story({
	args: { team: { ...WAYFINDING, members: WAYFINDING.members.slice(0, 1) } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Remove Team Wayfinding?" });
		await expect(dialog).toHaveTextContent(/Its member loses access/u);
	},
});

export const Closed = meta.story({
	args: { team: null },
	play: async () => {
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});
