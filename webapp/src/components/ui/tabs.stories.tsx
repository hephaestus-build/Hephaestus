import { checkPattern } from "@ui-sdk/core/testing";
import type { ComponentProps } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { expectNoPageOverflow } from "@/stories/reflow";

function ReviewTabs({
	variant,
	disabled = false,
	...props
}: ComponentProps<typeof Tabs> &
	Pick<ComponentProps<typeof TabsList>, "variant"> & { disabled?: boolean }) {
	return (
		<Tabs {...props}>
			<TabsList aria-label="Review" variant={variant}>
				<TabsTrigger value="summary">Summary</TabsTrigger>
				<TabsTrigger value="files" disabled={disabled}>
					Files
				</TabsTrigger>
			</TabsList>
			<TabsContent value="summary">Two changes requested.</TabsContent>
			<TabsContent value="files">Three files changed.</TabsContent>
		</Tabs>
	);
}

const meta = preview.meta({
	component: Tabs,
	subcomponents: { TabsList, TabsTrigger, TabsContent },
	tags: ["autodocs"],
	args: { onValueChange: fn() },
	render: (args) => <ReviewTabs {...args} />,
});

/** The named tab list has one tab stop and follows the tabs pattern. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await checkPattern(canvas.getByRole("tablist", { name: "Review" }), "tabs");
	},
});

/** Right Arrow selects the next tab and exposes its panel at 320 px. */
export const Line = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => <ReviewTabs {...args} variant="line" />,
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("tablist")).toHaveAttribute("data-variant", "line");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("tab", { name: "Files", selected: true })).toHaveFocus();
		await expect(canvas.getByRole("tabpanel", { name: "Files" })).toHaveTextContent(
			"Three files changed.",
		);
		await expect(args.onValueChange).toHaveBeenCalledWith(
			"files",
			expect.objectContaining({ reason: "list-navigation" }),
		);
		await expectNoPageOverflow();
	},
});

/** With manual activation, arrows move focus and Enter changes the selection. */
export const Manual = meta.story({
	args: { activation: "manual" },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("tab", { name: "Files", selected: false })).toHaveFocus();
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("tab", { name: "Files", selected: true })).toHaveFocus();
		await expect(args.onValueChange).toHaveBeenCalledWith(
			"files",
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** Down Arrow selects the next tab in a vertical list. */
export const Vertical = meta.story({
	args: { orientation: "vertical" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("tablist")).toHaveAttribute("aria-orientation", "vertical");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByRole("tab", { name: "Files", selected: true })).toHaveFocus();
	},
});

/** A disabled tab can receive focus without replacing the selected panel. */
export const Disabled = meta.story({
	render: (args) => <ReviewTabs {...args} disabled />,
	play: async ({ canvas, userEvent, args }) => {
		const files = canvas.getByRole("tab", { name: "Files" });
		await expect(files).toHaveAttribute("aria-disabled", "true");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}{Enter}");
		await expect(files).toHaveFocus();
		await expect(canvas.getByRole("tab", { name: "Summary", selected: true })).toBeVisible();
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A null selection leaves both panels hidden. */
export const NoSelection = meta.story({
	args: { value: null },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("tab", { selected: true })).toBeNull();
		await expect(canvas.queryByRole("tabpanel")).toBeNull();
	},
});

/** The selected tab remains distinct in dark mode. */
export const DarkMode = meta.story({
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/** Long labels grow the row instead of clipping the focused tab. */
export const LongLabels = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Tabs {...args}>
			<TabsList aria-label="Workspace settings">
				<TabsTrigger value="sync">Repository synchronization</TabsTrigger>
				<TabsTrigger value="updates">Notification preferences</TabsTrigger>
			</TabsList>
			<TabsContent value="sync">Choose repositories to sync.</TabsContent>
			<TabsContent value="updates">Choose when to receive updates.</TabsContent>
		</Tabs>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		const selected = canvas.getByRole("tab", { name: "Notification preferences", selected: true });
		await expect(selected).toHaveFocus();
		await expect(selected.scrollWidth).toBeLessThanOrEqual(selected.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

/** The marker tracks the selected tab in a right-to-left list with unequal labels. */
export const RightToLeft = meta.story({
	render: (args) => (
		<div dir="rtl">
			<ReviewTabs {...args} variant="line" />
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("tablist");
		const files = canvas.getByRole("tab", { name: "Files" });
		await userEvent.click(files);
		await expect(files).toHaveAttribute("aria-selected", "true");
		await waitFor(async () => {
			const marker = list.querySelector("[data-slot=tabs-indicator]");
			const bounds = files.getBoundingClientRect();
			const box = marker?.getBoundingClientRect();
			await expect(Math.abs((box?.left ?? -1) - bounds.left)).toBeLessThan(1);
			await expect(Math.abs((box?.width ?? -1) - bounds.width)).toBeLessThan(1);
		});
	},
});
