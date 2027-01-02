import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";

import { FINAL_PROJECT } from "./program-examples";
import { ProgramVersionDialog } from "./ProgramVersionDialog";

const meta = preview.meta({
	component: ProgramVersionDialog,
	render: (args) => (
		<DialogExample onClose={args.onClose}>
			{({ open, onClose }) => (
				<ProgramVersionDialog {...args} version={open ? args.version : null} onClose={onClose} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs },
	args: {
		version: 2,
		state: { status: "ready", program: FINAL_PROJECT },
		onClose: fn(),
	},
});

/** The whole version in words, with nothing to change. */
export const Default = meta.story({
	play: async () => {
		const version = within(await screen.findByRole("dialog", { name: "Version 2" }));
		await expect(version.getByText("3 days before First demo at 09:00")).toBeVisible();
		await expect(version.getByText("(due 35 days after the start)")).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
