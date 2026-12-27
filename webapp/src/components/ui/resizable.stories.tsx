import { type ComponentProps, useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { ButtonGroup } from "@/components/ui/button-group";
import {
	createResizableController,
	Resizable,
	ResizableHandle,
	ResizablePanel,
} from "@/components/ui/resizable";
import { useIsMobile } from "@/hooks/use-mobile";
import { expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";

function Files() {
	return (
		<div className="p-4">
			<h3 className="mb-2 font-medium">Files</h3>
			<ul className="space-y-1.5 text-muted-foreground">
				<li>ReviewQueue.tsx</li>
				<li>ReviewQueue.test.tsx</li>
				<li>
					<a
						href="#queue"
						className="rounded-sm underline underline-offset-4 focus-visible:outline-2 focus-visible:outline-ring"
					>
						queue.ts
					</a>
				</li>
			</ul>
		</div>
	);
}

function Notes() {
	return (
		<div className="p-4">
			<h3 className="mb-2 font-medium">Notes</h3>
			<p className="text-muted-foreground">
				Move the retry rule out of the component. A test can then check it without a render.
			</p>
		</div>
	);
}

/**
 * A window splitter (APG): a `separator` that takes focus, with a value from 0 to 100 for the size of the panel before it.
 * The SDK widens the hit area of the thin line to 10 px for a mouse and to 24 px for touch.
 */
const meta = preview.meta({
	component: Resizable,
	subcomponents: { ResizablePanel, ResizableHandle },
	argTypes: {
		orientation: { control: "inline-radio", options: ["horizontal", "vertical"] },
		variant: { control: "inline-radio", options: ["default", "outlined"] },
		step: { control: { type: "range", min: 1, max: 5, step: 1 } },
	},
	parameters: {
		controls: { include: ["orientation", "variant", "step", "disabled"] },
		layout: "padded",
	},
	args: {
		orientation: "horizontal",
		step: 1,
		disabled: false,
		variant: "outlined",
		className: "h-64 max-w-2xl text-sm",
		onLayoutChange: fn(),
		onLayoutCommit: fn(),
	},
	render: (args) => (
		<Resizable {...args}>
			<ResizablePanel defaultSize={40} minSize={25} maxSize={70}>
				<Files />
			</ResizablePanel>
			<ResizableHandle aria-label="Resize files" />
			<ResizablePanel>
				<Notes />
			</ResizablePanel>
		</Resizable>
	),
});

/** The divider takes focus and says its value. Arrow keys move it, Shift takes a larger step, and Home and End stop at the limits of the panels. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await waitFor(async () => expect(handle).toHaveAttribute("aria-valuenow", "40"));
		await expect(handle).toHaveAttribute("aria-orientation", "vertical");
		canvas.getByRole("link", { name: "queue.ts" }).focus();
		await userEvent.tab();
		await expectFocusRing(handle);
		const panel = canvas
			.getByRole("heading", { name: "Files" })
			.closest('[data-slot="resizable-panel"]');
		const before = panel?.getBoundingClientRect().width ?? Number.NaN;
		await userEvent.keyboard("{ArrowRight}");
		await expect(handle).toHaveAttribute("aria-valuenow", "41");
		await expect(panel?.getBoundingClientRect().width).toBeGreaterThan(before);
		await expect(args.onLayoutCommit).toHaveBeenLastCalledWith(
			[41, 59],
			expect.objectContaining({ reason: "step-key" }),
		);
		await userEvent.keyboard("{Shift>}{ArrowLeft}{/Shift}");
		await expect(handle).toHaveAttribute("aria-valuenow", "31");
		await userEvent.keyboard("{Home}");
		await expect(handle).toHaveAttribute("aria-valuenow", "25");
		await userEvent.keyboard("{End}");
		await expect(handle).toHaveAttribute("aria-valuenow", "70");
	},
});

/** The line, its grip and the card behind them keep their contrast on a dark page. */
export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** Panels in a column take a horizontal divider. Up and down arrows move it, and left and right do nothing. */
export const Vertical = meta.story({
	args: { orientation: "vertical" },
	play: async ({ canvas, userEvent }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await waitFor(async () => expect(handle).toHaveAttribute("aria-valuenow", "40"));
		await expect(handle).toHaveAttribute("aria-orientation", "horizontal");
		handle.focus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(handle).toHaveAttribute("aria-valuenow", "40");
		await userEvent.keyboard("{ArrowDown}");
		await expect(handle).toHaveAttribute("aria-valuenow", "41");
	},
});

/** Enter collapses a `collapsible` panel and Enter restores its size. While it is closed, nothing in it takes focus. */
export const Collapsible = meta.story({
	render: (args) => (
		<Resizable {...args}>
			<ResizablePanel defaultSize={40} minSize={25} collapsible>
				<Files />
			</ResizablePanel>
			<ResizableHandle aria-label="Resize files" />
			<ResizablePanel minSize={40}>
				<Notes />
			</ResizablePanel>
		</Resizable>
	),
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await waitFor(async () => expect(handle).toHaveAttribute("aria-valuenow", "40"));
		handle.focus();
		await userEvent.keyboard("{Enter}");
		await expect(handle).toHaveAttribute("aria-valuenow", "0");
		await expect(args.onLayoutCommit).toHaveBeenLastCalledWith(
			[0, 100],
			expect.objectContaining({ reason: "collapse" }),
		);
		await userEvent.tab({ shift: true });
		await expect(canvas.getByText("queue.ts")).not.toHaveFocus();
		handle.focus();
		await userEvent.keyboard("{Enter}");
		await expect(handle).toHaveAttribute("aria-valuenow", "40");
	},
});

function WithPresets(args: ComponentProps<typeof Resizable>) {
	const [layout] = useState(createResizableController);
	return (
		<div className="max-w-2xl space-y-3">
			<ButtonGroup aria-label="Panel sizes">
				<Button
					variant="outline"
					size="sm"
					onClick={() => {
						layout.setLayout([30, 70]);
					}}
				>
					More notes
				</Button>
				<Button
					variant="outline"
					size="sm"
					onClick={() => {
						layout.setLayout([50, 50]);
					}}
				>
					Equal
				</Button>
				<Button
					variant="outline"
					size="sm"
					onClick={() => {
						layout.setLayout([70, 30]);
					}}
				>
					More files
				</Button>
			</ButtonGroup>
			<Resizable {...args} controller={layout}>
				<ResizablePanel defaultSize={30} minSize={25}>
					<Files />
				</ResizablePanel>
				<ResizableHandle aria-label="Resize files" />
				<ResizablePanel minSize={25}>
					<Notes />
				</ResizablePanel>
			</Resizable>
		</div>
	);
}

/** Buttons set the size with one press, for a person who cannot drag and has no keyboard ([WCAG 2.5.7](https://www.w3.org/WAI/WCAG22/Understanding/dragging-movements.html)). */
export const SizeButtons = meta.story({
	render: (args) => <WithPresets {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await waitFor(async () => expect(handle).toHaveAttribute("aria-valuenow", "30"));
		await userEvent.click(canvas.getByRole("button", { name: "Equal" }));
		await expect(handle).toHaveAttribute("aria-valuenow", "50");
		await expect(args.onLayoutChange).toHaveBeenLastCalledWith(
			[50, 50],
			expect.objectContaining({ reason: "imperative" }),
		);
	},
});

/** A group inside a panel. Each divider moves its own group, and only the outer group has a frame. */
export const Nested = meta.story({
	render: (args) => (
		<Resizable {...args}>
			<ResizablePanel defaultSize={40} minSize={25}>
				<Files />
			</ResizablePanel>
			<ResizableHandle aria-label="Resize files" />
			<ResizablePanel minSize={30}>
				<Resizable orientation="vertical">
					<ResizablePanel defaultSize={60} minSize={30}>
						<Notes />
					</ResizablePanel>
					<ResizableHandle aria-label="Resize notes" />
					<ResizablePanel minSize={20}>
						<p className="p-4 text-muted-foreground">All tests passed.</p>
					</ResizablePanel>
				</Resizable>
			</ResizablePanel>
		</Resizable>
	),
	play: async ({ canvas, userEvent }) => {
		const files = canvas.getByRole("separator", { name: "Resize files" });
		const notes = canvas.getByRole("separator", { name: "Resize notes" });
		await waitFor(async () => expect(notes).toHaveAttribute("aria-valuenow", "60"));
		notes.focus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(notes).toHaveAttribute("aria-valuenow", "59");
		await expect(files).toHaveAttribute("aria-valuenow", "40");
	},
});

/** A disabled group leaves the tab order and shows a plain line with no grip. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ args, canvas, userEvent }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await expect(handle).toHaveAttribute("aria-disabled", "true");
		await expect(handle.firstElementChild).not.toBeVisible();
		canvas.getByRole("link", { name: "queue.ts" }).focus();
		await userEvent.tab();
		await expect(handle).not.toHaveFocus();
		await expect(args.onLayoutChange).not.toHaveBeenCalled();
	},
});

/** In a right-to-left page the first panel is on the right. Left arrow makes it larger, because the divider moves left. */
export const RightToLeft = meta.story({
	args: { dir: "rtl" },
	play: async ({ canvas, userEvent }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await waitFor(async () => expect(handle).toHaveAttribute("aria-valuenow", "40"));
		handle.focus();
		const before = handle.getBoundingClientRect().left;
		await userEvent.keyboard("{ArrowLeft}");
		await expect(handle).toHaveAttribute("aria-valuenow", "41");
		await expect(handle.getBoundingClientRect().left).toBeLessThan(before);
	},
});

function Stacking(args: ComponentProps<typeof Resizable>) {
	return (
		<Resizable {...args} orientation={useIsMobile() ? "vertical" : "horizontal"}>
			<ResizablePanel defaultSize={50} minSize={25}>
				<Files />
			</ResizablePanel>
			<ResizableHandle aria-label="Resize files" />
			<ResizablePanel minSize={25}>
				<Notes />
			</ResizablePanel>
		</Resizable>
	);
}

/** At 320 px the panels stack, and each one scrolls when its content does not fit. */
export const Reflow = meta.story({
	parameters: { controls: { include: ["variant", "step", "disabled"] } },
	args: { className: "h-72 text-sm" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => <Stacking {...args} />,
	play: async ({ canvas }) => {
		const handle = canvas.getByRole("separator", { name: "Resize files" });
		await waitFor(async () => expect(handle).toHaveAttribute("aria-orientation", "horizontal"));
		await expectNoPageOverflow();
	},
});
