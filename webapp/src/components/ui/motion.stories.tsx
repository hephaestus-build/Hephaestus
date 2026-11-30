import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, screen } from "storybook/test";

import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { deferred } from "@/test/async";

// Test-only, hidden from Storybook (`!dev`): these pin the rules of `webapp/DESIGN.md` § Motion on
// what reduced motion leaves alone, because the story tests run under it. A popup's computed
// `animation-name` survives the zero animation time of `.storybook/vitest.setup.ts`: "enter" when the
// popup animates, "none" when it opens at once.
const meta = {
	tags: ["!dev"],
	parameters: { chromatic: { disableSnapshot: true } },
} satisfies Meta;

export default meta;
type Story = StoryObj<typeof meta>;

const animationName = (element: Element) => getComputedStyle(element).animationName;

export const TooltipWaitsThenAdjacentOpensAtOnce: Story = {
	render: () => (
		<div className="flex gap-2">
			<Tooltip>
				<TooltipTrigger render={<Button variant="outline" />}>Copy</TooltipTrigger>
				<TooltipContent>Copy message</TooltipContent>
			</Tooltip>
			<Tooltip>
				<TooltipTrigger render={<Button variant="outline" />}>Reply</TooltipTrigger>
				<TooltipContent>Reply in thread</TooltipContent>
			</Tooltip>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.hover(canvas.getByRole("button", { name: "Copy" }));
		// Well inside the 600 ms delay: a provider with `delay={0}` would have opened it.
		const waited = deferred();
		setTimeout(waited.resolve, 300);
		await waited.promise;
		await expect(screen.queryByText("Copy message")).toBeNull();

		const first = await screen.findByText(
			"Copy message",
			{ selector: "[data-slot=tooltip-content]" },
			{ timeout: 2000 },
		);
		await expect(first).not.toHaveAttribute("data-instant");
		await expect(animationName(first)).toBe("enter");

		// The root provider groups the two, so the neighbour skips the delay and the animation.
		await userEvent.hover(canvas.getByRole("button", { name: "Reply" }));
		const adjacent = await screen.findByText("Reply in thread", {
			selector: "[data-slot=tooltip-content]",
		});
		await expect(adjacent).toHaveAttribute("data-instant", "delay");
		await expect(animationName(adjacent)).toBe("none");
	},
};

function ActionsMenu() {
	return (
		<DropdownMenu>
			<DropdownMenuTrigger render={<Button variant="outline" />}>Actions</DropdownMenuTrigger>
			<DropdownMenuContent>
				<DropdownMenuItem>Rename</DropdownMenuItem>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

// Base UI puts `role="menu"` on the popup itself.
const menuPopup = async () => screen.findByRole("menu");

export const MenuFromKeyboardOpensAtOnce: Story = {
	render: () => <ActionsMenu />,
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Actions" }).focus();
		await userEvent.keyboard("{Enter}");
		const popup = await menuPopup();
		await expect(popup).toHaveAttribute("data-instant", "click");
		await expect(animationName(popup)).toBe("none");
	},
};

export const MenuFromPointerFadesWithoutScale: Story = {
	render: () => <ActionsMenu />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions" }));
		const popup = await menuPopup();
		await expect(popup).not.toHaveAttribute("data-instant");
		await expect(animationName(popup)).toBe("enter");
		// Reduced motion keeps the fade and drops the scale from 0.95.
		await expect(getComputedStyle(popup).getPropertyValue("--tw-enter-scale")).toBe("1");
	},
};

export const SelectOpensAtOnce: Story = {
	render: () => (
		<Select items={[{ value: "propose", label: "Propose" }]} defaultValue="propose">
			<SelectTrigger aria-label="Feedback mode">
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label="Feedback mode">
				<SelectItem value="propose">Propose</SelectItem>
			</SelectContent>
		</Select>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Feedback mode" }));
		// The listbox is the list inside the popup, which carries the classes.
		const listbox = await screen.findByRole("listbox");
		const popup = listbox.closest("[data-slot=select-content]");
		if (popup === null) {
			throw new Error("The listbox has no select-content popup.");
		}
		await expect(animationName(popup)).toBe("none");
	},
};
