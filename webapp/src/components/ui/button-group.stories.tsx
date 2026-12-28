import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText, ButtonGroupSeparator } from "@/components/ui/button-group";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: ButtonGroup,
	subcomponents: { ButtonGroupText, ButtonGroupSeparator },
	parameters: { layout: "padded", controls: { include: ["orientation"] } },
	argTypes: { orientation: { control: "inline-radio", options: ["horizontal", "vertical"] } },
	globals: { viewport: { value: "reflow" } },
	args: {
		orientation: "horizontal",
		"aria-label": "Review actions",
		children: (
			<>
				<Button variant="outline">Previous</Button>
				<Button variant="outline">Next</Button>
				<Button variant="outline">Done</Button>
			</>
		),
	},
});

export const TabOrder = meta.story({
	args: { onClick: fn() },
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Review actions" });
		const previous = within(group).getByRole("button", { name: "Previous" });
		const next = within(group).getByRole("button", { name: "Next" });
		const done = within(group).getByRole("button", { name: "Done" });

		await expect(group).toHaveAttribute("data-orientation", "horizontal");
		await userEvent.tab();
		await expect(previous).toHaveFocus();
		await userEvent.tab();
		await expect(next).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledOnce();
		await userEvent.tab();
		await expect(done).toHaveFocus();
		await userEvent.tab({ shift: true });
		await expect(next).toHaveFocus();
		await expectNoPageOverflow();
	},
});

export const Vertical = meta.story({
	args: { orientation: "vertical" },
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Review actions" });
		const previous = within(group).getByRole("button", { name: "Previous" });
		const next = within(group).getByRole("button", { name: "Next" });

		await expect(group).toHaveAttribute("data-orientation", "vertical");
		await expect(previous.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			next.getBoundingClientRect().top,
		);
		await userEvent.tab();
		await expect(previous).toHaveFocus();
		await userEvent.tab();
		await expect(next).toHaveFocus();
		await expectNoPageOverflow();
	},
});

export const RightToLeft = meta.story({
	args: { dir: "rtl", orientation: "horizontal" },
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Review actions" });
		const previous = within(group).getByRole("button", { name: "Previous" });
		const next = within(group).getByRole("button", { name: "Next" });
		const done = within(group).getByRole("button", { name: "Done" });

		await expect(group).toHaveAttribute("data-orientation", "horizontal");
		await expect(previous.getBoundingClientRect().left).toBeGreaterThanOrEqual(
			next.getBoundingClientRect().right,
		);
		await expect(getComputedStyle(previous).borderTopLeftRadius).toBe("0px");
		await expect(getComputedStyle(previous).borderTopRightRadius).not.toBe("0px");
		await expect(getComputedStyle(done).borderTopRightRadius).toBe("0px");
		await expect(getComputedStyle(done).borderTopLeftRadius).not.toBe("0px");
		await userEvent.tab();
		await expect(previous).toHaveFocus();
		await userEvent.tab();
		await expect(next).toHaveFocus();
		await userEvent.tab();
		await expect(done).toHaveFocus();
		await expectNoPageOverflow();
	},
});

/** Long commands wrap inside a single joined outline. */
export const LongLabels = meta.story({
	args: {
		children: (
			<>
				<Button variant="outline">Previous repository</Button>
				<Button variant="outline">Next repository</Button>
				<Button variant="outline">Finish review</Button>
			</>
		),
	},
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		for (const action of canvas.getAllByRole("button")) {
			await expect(action.scrollWidth).toBeLessThanOrEqual(action.clientWidth);
		}
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
