import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { expectDismissed } from "@/stories/overlay";

import { LevelPending } from "./LevelPending";

const meta = preview.meta({
	component: LevelPending,
	args: { onClose: fn() },
});

/**
 * The code of the first level takes more than a second: the drawer opens in the place of the level,
 * and the reader can close it.
 */
export const Default = meta.story({
	parameters: { chromatic: { delay: 1500 } },
	play: async ({ args, userEvent }) => {
		// A load of less than a second shows nothing.
		await expect(screen.queryByRole("dialog")).toBeNull();
		await screen.findByRole("dialog", { name: "Loading details…" }, { timeout: 5000 });
		await userEvent.click(await screen.findByRole("button", { name: "Close" }));
		await expect(args.onClose).toHaveBeenCalledOnce();
		await expectDismissed();
	},
});
