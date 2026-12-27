import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { expectTouchTarget } from "@/test/controls";

import { DetailPath } from "./DetailPath";

const meta = preview.meta({
	component: DetailPath,
	args: {
		behind: [
			{ label: "Practice profile", depth: 0 },
			{ label: "All practice groups", depth: 1 },
			{ label: "Packaging work for review", depth: 2 },
		],
		current: "Practice",
		onClose: fn(),
	},
	tags: ["autodocs"],
});

/** Three levels over the page: every crumb behind closes down to its own depth. */
export const ThreeDeep = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const path = canvas.getByRole("list", { name: "Path" });
		await expect(path).toHaveTextContent(
			"Practice profileAll practice groupsPackaging work for reviewPractice",
		);
		await expect(canvas.getByText("Practice")).toHaveAttribute("aria-current", "location");
		// The crumb's pointer target reaches the 24 px minimum although the text is smaller.
		const crumb = canvas.getByRole("button", { name: "All practice groups" });
		await expectTouchTarget(crumb);
		await userEvent.click(crumb);
		await expect(args.onClose).toHaveBeenCalledWith(1);
		await userEvent.click(canvas.getByRole("button", { name: "Practice profile" }));
		await expect(args.onClose).toHaveBeenCalledWith(0);
	},
});

/** One level over the page: the page is the only crumb behind. */
export const OneOverThePage = meta.story({
	args: {
		behind: [{ label: "Practice profile", depth: 0 }],
		current: "Group",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await expect(canvas.getByRole("button", { name: "Practice profile" })).toBeVisible();
	},
});

/** A short path keeps the parent handy. The menu takes a keyboard user back to any earlier level. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		const path = canvas.getByRole("list", { name: "Path" });
		const parent = canvas.getByRole("button", { name: "Packaging work for review" });
		const current = canvas.getByText("Practice");
		await expect(path.scrollWidth).toBeLessThanOrEqual(path.clientWidth + 1);
		await expect(parent.getBoundingClientRect().top).toBeLessThan(
			current.getBoundingClientRect().bottom,
		);
		await userEvent.tab();
		const trigger = canvas.getByRole("button", { name: "Earlier levels" });
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(await screen.findByRole("menuitem", { name: "Practice profile" })).toBeVisible();
		await userEvent.keyboard("{End}{Enter}");
		await expect(args.onClose).toHaveBeenCalledWith(1);
	},
});
