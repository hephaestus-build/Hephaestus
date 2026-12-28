import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuCheckboxItem,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuRadioGroup,
	DropdownMenuRadioItem,
	DropdownMenuSeparator,
	DropdownMenuShortcut,
	DropdownMenuSub,
	DropdownMenuSubContent,
	DropdownMenuSubTrigger,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";

const onSelect = fn();

type MenuOptions = Pick<React.ComponentProps<typeof DropdownMenuContent>, "align">;

const meta = preview.type<{ args: MenuOptions }>().meta({
	component: DropdownMenu,
	subcomponents: {
		DropdownMenuCheckboxItem,
		DropdownMenuContent,
		DropdownMenuGroup,
		DropdownMenuItem,
		DropdownMenuLabel,
		DropdownMenuRadioGroup,
		DropdownMenuRadioItem,
		DropdownMenuSeparator,
		DropdownMenuShortcut,
		DropdownMenuSub,
		DropdownMenuSubContent,
		DropdownMenuSubTrigger,
		DropdownMenuTrigger,
	},
	argTypes: {
		align: { control: "inline-radio", options: ["start", "center", "end"] },
		loop: {
			control: "boolean",
			description: "Wrap from the last item to the first with Down Arrow.",
		},
	},
	parameters: { layout: "centered" },
	args: { align: "start", loop: true, onOpenChange: fn() },
	render: ({ align, ...args }) => (
		<DropdownMenu {...args}>
			<DropdownMenuTrigger render={<Button variant="outline" />}>Actions</DropdownMenuTrigger>
			<DropdownMenuContent align={align}>
				<DropdownMenuItem onSelect={onSelect}>Rename</DropdownMenuItem>
				<DropdownMenuItem>Duplicate</DropdownMenuItem>
			</DropdownMenuContent>
		</DropdownMenu>
	),
});

export const Default = meta.story();

/** The open menu follows the WAI-ARIA menu pattern. */
export const FollowsTheMenuPattern = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions" }));
		const menu = await screen.findByRole("menu");
		// A pointer open moves focus into the menu a frame later, after the browser's own focus change.
		await waitFor(async () => expect(menu.contains(document.activeElement)).toBe(true));
		await checkPattern(menu, "menu");
	},
});

/** An item runs its action for a press, and the menu closes. */
export const PressRunsTheItem = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: "Rename" }));
		await expect(onSelect).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("menu")).toBeNull());
	},
});

/** Enter and Space run an item as a press does: UI SDK sends no click for a plain item. */
export const KeysRunTheItem = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Actions" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(screen.getByRole("menuitem", { name: "Rename" })).toHaveFocus(),
		);
		await userEvent.keyboard("{Enter}");
		await expect(onSelect).toHaveBeenCalledOnce();
		await waitFor(async () => expect(trigger).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(screen.getByRole("menuitem", { name: "Rename" })).toHaveFocus(),
		);
		await userEvent.keyboard(" ");
		await expect(onSelect).toHaveBeenCalledTimes(2);
	},
});

/** Arrow keys move focus without running an action. Escape returns focus to the trigger. */
export const DarkMode = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Actions" });
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}");
		await waitFor(async () =>
			expect(screen.getByRole("menuitem", { name: "Rename" })).toHaveFocus(),
		);
		await userEvent.keyboard("{ArrowDown}");
		await expect(screen.getByRole("menuitem", { name: "Duplicate" })).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(onSelect).not.toHaveBeenCalled();
	},
});

/** The caller can refuse a change without closing the menu or losing keyboard focus. */
export const RefusedChoice = meta.story({
	render: ({ align, ...args }) => (
		<DropdownMenu {...args}>
			<DropdownMenuTrigger render={<Button variant="outline" />}>Sort by</DropdownMenuTrigger>
			<DropdownMenuContent align={align}>
				<DropdownMenuRadioGroup
					defaultValue="date"
					onValueChange={(_value, details) => details.cancel()}
				>
					<DropdownMenuRadioItem value="date">Date</DropdownMenuRadioItem>
					<DropdownMenuRadioItem value="name">Name</DropdownMenuRadioItem>
				</DropdownMenuRadioGroup>
			</DropdownMenuContent>
		</DropdownMenu>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Sort by" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		const date = await screen.findByRole("menuitemradio", { name: "Date" });
		await waitFor(async () => expect(date).toHaveFocus());
		await userEvent.keyboard("{ArrowDown}{Enter}");
		const name = screen.getByRole("menuitemradio", { name: "Name" });
		await expect(name).toHaveFocus();
		await expect(name).not.toBeChecked();
		await expect(date).toBeChecked();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});
