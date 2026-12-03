import { expect, fireEvent, screen, spyOn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

// Test-only, hidden from Storybook (`!dev`): these pin the rules of `webapp/DESIGN.md` § Motion on
// what reduced motion leaves alone, because the story tests run under it. A popup's computed
// `transition-property` survives the zero animation time of `.storybook/preview.tsx`: it names
// `opacity` when the popup fades, and is "none" when it opens at once (`data-instant`).
const meta = preview.meta({
	tags: ["!dev"],
	parameters: { chromatic: { disableSnapshot: true } },
});

const transitioned = (element: Element) => getComputedStyle(element).transitionProperty;

export const TooltipWaitsThenAdjacentOpensAtOnce = meta.story({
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
		const trigger = canvas.getByRole("button", { name: "Copy" });
		const browser: Window = window;
		const timers = spyOn(browser, "setTimeout").mockReturnValue(0);
		let openTooltip;
		try {
			await fireEvent.pointerEnter(trigger, { pointerType: "mouse" });
			openTooltip = timers.mock.calls.find(([, delay]) => delay === 600)?.[0];
		} finally {
			timers.mockRestore();
		}
		if (typeof openTooltip !== "function") {
			throw new Error("Hover did not schedule the 600 ms tooltip delay.");
		}
		await expect(screen.queryByText("Copy message", { ignore: "[hidden], [hidden] *" })).toBeNull();
		Reflect.apply(openTooltip, window, []);

		const first = await screen.findByText(
			"Copy message",
			{ selector: "[data-slot=tooltip-content]" },
			{ timeout: 2000 },
		);
		await waitFor(async () => expect(first).toHaveAttribute("data-open"), { timeout: 2000 });
		await expect(first).not.toHaveAttribute("data-instant");
		await expect(transitioned(first)).toContain("opacity");

		// UI SDK groups the two, so the neighbour skips the delay and the transition.
		await userEvent.hover(canvas.getByRole("button", { name: "Reply" }));
		const adjacent = await screen.findByText("Reply in thread", {
			selector: "[data-slot=tooltip-content]",
		});
		await waitFor(async () => expect(adjacent).toHaveAttribute("data-instant"));
		await expect(transitioned(adjacent)).toBe("none");
	},
});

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

const menuPopup = async () => screen.findByRole("menu");

export const MenuFromKeyboardOpensAtOnce = meta.story({
	render: () => <ActionsMenu />,
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Actions" }).focus();
		await userEvent.keyboard("{Enter}");
		const popup = await menuPopup();
		await expect(popup).toHaveAttribute("data-instant");
		await expect(transitioned(popup)).toBe("none");
	},
});

export const MenuFromPointerFadesWithoutScale = meta.story({
	render: () => <ActionsMenu />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Actions" }));
		const popup = await menuPopup();
		await expect(popup).not.toHaveAttribute("data-instant");
		await expect(transitioned(popup)).toContain("opacity");
		// Reduced motion keeps the fade and drops the scale from 0.95: every scale class is motion-safe.
		const scales = [...popup.classList].filter((name) => name.includes("scale-95"));
		await expect(scales).not.toHaveLength(0);
		await expect(scales.filter((name) => !name.startsWith("motion-safe:"))).toEqual([]);
	},
});

export const PopoverFromKeyboardOpensAtOnce = meta.story({
	render: () => (
		<Popover>
			<PopoverTrigger render={<Button variant="outline" />}>Details</PopoverTrigger>
			<PopoverContent aria-label="Details">Held until the review finishes.</PopoverContent>
		</Popover>
	),
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Details" }).focus();
		await userEvent.keyboard("{Enter}");
		const popup = await screen.findByRole("dialog", { name: "Details" });
		await expect(popup).toHaveAttribute("data-instant");
		await expect(transitioned(popup)).toBe("none");
		await userEvent.keyboard("{Escape}");
		await expect(popup).toHaveAttribute("data-instant");
	},
});

export const SelectOpensAtOnce = meta.story({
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
		await expect(transitioned(popup)).toBe("all");
		await expect(getComputedStyle(popup).animationName).toBe("none");
	},
});
