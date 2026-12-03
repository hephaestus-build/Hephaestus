import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "./table";

const meta = preview.meta({
	component: Table,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	decorators: [
		(Story) => (
			<div className="grid min-w-0 justify-items-start gap-2">
				<Button>Before the table</Button>
				<Story />
				<Button>After the table</Button>
			</div>
		),
	],
	args: {
		children: (
			<>
				<TableCaption>Review counts</TableCaption>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col">Work</TableHead>
						<TableHead scope="col">Reviews</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					<TableRow variant="static">
						<TableCell>Pull requests</TableCell>
						<TableCell numeric>12</TableCell>
					</TableRow>
				</TableBody>
			</>
		),
	},
});

export const FitsWithoutATabStop = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "Review counts" });
		await expect(table.parentElement).not.toHaveAttribute("tabindex");
		await expect(table.parentElement).not.toHaveAttribute("data-overflowing");
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Before the table" })).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "After the table" })).toHaveFocus();
	},
});

export const UnnamedOverflowIsATabStopWithoutARegion = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		className: "min-w-lg",
		children: (
			<TableBody>
				<TableRow variant="static">
					<TableCell>Pull requests</TableCell>
					<TableCell numeric>12</TableCell>
				</TableRow>
			</TableBody>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table");
		await waitFor(async () => {
			await expect(table.parentElement).toHaveAttribute("data-overflowing");
		});
		await expect(table.parentElement).not.toHaveAttribute("role");
		await expect(table.parentElement).not.toHaveAttribute("aria-labelledby");

		await userEvent.tab();
		await userEvent.tab();
		await expect(table.parentElement).toHaveFocus();
	},
});

export const ControlsInsideKeepTheirOwnTabStops = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		className: "min-w-lg",
		children: (
			<>
				<TableCaption>Members</TableCaption>
				<TableBody>
					<TableRow variant="static">
						<TableCell>Ada</TableCell>
						<TableCell>
							<Button size="sm">Remove Ada</Button>
						</TableCell>
					</TableRow>
				</TableBody>
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "Members" });
		await waitFor(async () => {
			await expect(table.parentElement).toHaveAttribute("data-overflowing");
		});
		await expect(table.parentElement).not.toHaveAttribute("tabindex");
		await expect(table.parentElement).not.toHaveAttribute("role");

		await userEvent.tab();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Remove Ada" })).toHaveFocus();
	},
});

export const FocusStaysWhenOverflowEnds = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { className: "min-w-lg" },
	play: async ({ canvas, userEvent }) => {
		const scroller = await canvas.findByRole("region", { name: "Review counts" });
		await userEvent.tab();
		await userEvent.tab();
		await expect(scroller).toHaveFocus();

		canvas.getByRole("table", { name: "Review counts" }).classList.remove("min-w-lg");
		await waitFor(async () => {
			await expect(scroller).not.toHaveAttribute("data-overflowing");
		});
		await expect(scroller).toHaveFocus();
		await expect(scroller).toHaveAttribute("tabindex", "0");

		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "After the table" })).toHaveFocus();
		await expect(scroller).not.toHaveAttribute("tabindex");
	},
});

export const OverflowAddsANamedTabStop = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { className: "min-w-lg" },
	play: async ({ canvas, userEvent }) => {
		const scroller = await canvas.findByRole("region", { name: "Review counts" });
		await expect(scroller).toHaveAttribute("data-overflowing");
		await expectNoPageOverflow();

		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Before the table" })).toHaveFocus();
		await userEvent.tab();
		await expect(scroller).toHaveFocus();
		await expect(getComputedStyle(scroller).outlineWidth).toBe("2px");

		// Native keys are sent by the browser runner, since synthetic key events cannot scroll.
		if (Reflect.has(globalThis, "__vitest_browser__")) {
			const { userEvent: browserUser } = await import("vite-plus/test/browser/context");
			await browserUser.keyboard("{ArrowRight}");
			await waitFor(() => {
				void expect(scroller.scrollLeft).toBeGreaterThan(0);
			});
		}

		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "After the table" })).toHaveFocus();
	},
});
