import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { OFFERED } from "./fixtures";
import { WithdrawReviewSetupDialog } from "./WithdrawReviewSetupDialog";

const meta = preview.meta({
	component: WithdrawReviewSetupDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<WithdrawReviewSetupDialog {...args} team={open ? args.team : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: { team: OFFERED, onConfirm: fn(), onClose: fn() },
});

/** The confirmation says what a withdrawal does, and that a review that already started keeps its setup. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("alertdialog", {
			name: "Withdraw the review setup of Team Wayfinding?",
		});
		await expect(dialog).toHaveTextContent(
			/The team has no review setup until you offer one again\./u,
		);
		await expect(dialog).toHaveTextContent(/A review that already started keeps its setup\./u);
		await expect(dialog).toHaveAttribute("data-agent-hidden");
		await userEvent.click(screen.getByRole("button", { name: "Withdraw review setup" }));
		await expect(args.onConfirm).toHaveBeenCalledWith(OFFERED);
		await expect(args.onClose).toHaveBeenCalled();
	},
});

/** Cancel withdraws nothing. */
export const Cancel = meta.story({
	play: async ({ args }) => {
		await userEvent.click(await screen.findByRole("button", { name: "Cancel" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await expect(args.onClose).toHaveBeenCalled();
	},
});
