import type { Meta, StoryObj } from "@storybook/react-vite";
import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, screen, waitFor } from "storybook/test";

import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";

const meta = {
	component: DropdownMenuItem,
	parameters: { layout: "centered" },
	args: { onSelect: fn() },
	render: (args) => (
		<DropdownMenu>
			<DropdownMenuTrigger render={<Button variant="outline" />}>Actions</DropdownMenuTrigger>
			<DropdownMenuContent>
				<DropdownMenuItem {...args}>Rename</DropdownMenuItem>
				<DropdownMenuItem>Duplicate</DropdownMenuItem>
			</DropdownMenuContent>
		</DropdownMenu>
	),
} satisfies Meta<typeof DropdownMenuItem>;

export default meta;
type Story = StoryObj<typeof meta>;

/** The open menu follows the WAI-ARIA menu pattern. */
export const FollowsTheMenuPattern: Story = {
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions" }));
		const menu = await screen.findByRole("menu");
		// A pointer open moves focus into the menu a frame later, after the browser's own focus change.
		await waitFor(async () => expect(menu.contains(document.activeElement)).toBe(true));
		await checkPattern(menu, "menu");
	},
};

/** An item runs its action for a press, and the menu closes. */
export const PressRunsTheItem: Story = {
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: "Rename" }));
		await expect(args.onSelect).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("menu")).toBeNull());
	},
};

/** Enter and Space run an item as a press does: UI SDK sends no click for a plain item. */
export const KeysRunTheItem: Story = {
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Actions" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(screen.getByRole("menuitem", { name: "Rename" })).toHaveFocus(),
		);
		await userEvent.keyboard("{Enter}");
		await expect(args.onSelect).toHaveBeenCalledOnce();
		await waitFor(async () => expect(trigger).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(screen.getByRole("menuitem", { name: "Rename" })).toHaveFocus(),
		);
		await userEvent.keyboard(" ");
		await expect(args.onSelect).toHaveBeenCalledTimes(2);
	},
};
