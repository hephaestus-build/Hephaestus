import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, waitFor } from "storybook/test";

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

const meta = {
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
} satisfies Meta<typeof Table>;

export default meta;
type Story = StoryObj<typeof meta>;

export const FitsWithoutATabStop: Story = {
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
};

export const OverflowAddsANamedTabStop: Story = {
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
			const { userEvent: browserUser } = await import("@vitest/browser/context");
			await browserUser.keyboard("{ArrowRight}");
			await waitFor(() => {
				void expect(scroller.scrollLeft).toBeGreaterThan(0);
			});
		}

		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "After the table" })).toHaveFocus();
	},
};
