import type { ComponentProps } from "react";
import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";
import { RepositoryTable } from "@/stories/RepositoryTable";

import {
	TableFooter,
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
	subcomponents: {
		TableBody,
		TableCaption,
		TableCell,
		TableFooter,
		TableHead,
		TableHeader,
		TableRow,
	},
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-2xl">
				<Story />
			</div>
		),
	],
});

/** Sort by project, reviews or merged pull requests. The total stays below the data. */
export const Sortable = meta.story({
	args: { "aria-label": "Repository activity", bordered: true },
	render: (args) => <RepositoryTable {...args} />,
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "Repository activity" }));
		const merged = table.getByRole("columnheader", { name: "Merged" });
		const first = () => table.getAllByRole("rowheader")[0];
		await expect(first()).toHaveTextContent("atlas");
		await userEvent.click(within(merged).getByRole("button"));
		await expect(merged).toHaveAttribute("aria-sort", "descending");
		await expect(first()).toHaveTextContent("api");
		await userEvent.keyboard("{Enter}");
		await expect(merged).toHaveAttribute("aria-sort", "ascending");
		await expect(first()).toHaveTextContent("mobile");
		await expect(table.getAllByRole("rowheader").at(-1)).toHaveTextContent("Total");
		await expectNoPageOverflow();
	},
});

/** A short comparison needs only scoped headers and a caption. */
export const Compact = meta.story({
	args: {
		children: (
			<>
				<TableCaption>Review counts</TableCaption>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col">Work</TableHead>
						<TableHead scope="col" numeric className="text-end">
							Reviews
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					<TableRow variant="static">
						<TableHead scope="row" variant="body">
							Pull requests
						</TableHead>
						<TableCell numeric className="text-end">
							12
						</TableCell>
					</TableRow>
					<TableRow variant="static">
						<TableHead scope="row" variant="body">
							Issues
						</TableHead>
						<TableCell numeric className="text-end">
							4
						</TableCell>
					</TableRow>
				</TableBody>
			</>
		),
	},
});

/** On a narrow screen the table scrolls sideways, and each button keeps its label on one line. */
export const ButtonsInCells = meta.story({
	args: {
		"aria-label": "Connections",
		children: (
			<>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col">Connection</TableHead>
						<TableHead scope="col">Last change</TableHead>
						<TableHead scope="col">Actions</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					<TableRow>
						<TableHead scope="row" variant="body">
							Shared language models
						</TableHead>
						<TableCell>
							<Button variant="ghost" size="sm">
								View details
							</Button>
						</TableCell>
						<TableCell>
							<div className="flex justify-end gap-1">
								<Button variant="outline" size="sm">
									Manage models
								</Button>
								<Button variant="outline" size="sm">
									Appoint owner
								</Button>
							</div>
						</TableCell>
					</TableRow>
				</TableBody>
			</>
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement }) => {
		for (const button of canvas.getAllByRole("button")) {
			const label = document.createRange();
			label.selectNodeContents(button);
			await expect(label.getClientRects()).toHaveLength(1);
			await expect(button.scrollWidth).toBeLessThanOrEqual(button.clientWidth);
		}
		await expectTablesScrollInPlace(canvasElement, { expectOverflow: true });
		await expectNoPageOverflow();
	},
});

/** A cell that brings its own padding gets exactly that padding, also on a wide screen. */
export const CellWithItsOwnPadding = meta.story({
	args: {
		"aria-label": "Review counts",
		children: (
			<TableBody>
				<TableRow variant="static">
					<TableCell>Pull requests</TableCell>
					<TableCell className="px-0">12</TableCell>
					<TableCell className="p-0">4</TableCell>
				</TableRow>
			</TableBody>
		),
	},
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas }) => {
		const sides = (name: string) => {
			const { paddingLeft, paddingRight } = getComputedStyle(canvas.getByRole("cell", { name }));
			return [paddingLeft, paddingRight];
		};
		await expect(sides("Pull requests")).toStrictEqual(["12px", "12px"]);
		await expect(sides("12")).toStrictEqual(["0px", "0px"]);
		await expect(sides("4")).toStrictEqual(["0px", "0px"]);
	},
});

function TabStops(props: ComponentProps<typeof Table>) {
	return (
		<div className="grid min-w-0 justify-items-start gap-2">
			<Button>Before the table</Button>
			<Table {...props} />
			<Button>After the table</Button>
		</div>
	);
}

export const FitsWithoutATabStop = meta.story({
	args: Compact.input.args,
	tags: ["!dev", "!autodocs"],
	render: TabStops,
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

export const UnnamedOverflowIsAPlainTabStop = meta.story({
	tags: ["!dev", "!autodocs"],
	render: TabStops,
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
	tags: ["!dev", "!autodocs"],
	render: TabStops,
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
	tags: ["!dev", "!autodocs"],
	render: TabStops,
	globals: { viewport: { value: "reflow" } },
	args: { ...Compact.input.args, className: "min-w-lg" },
	play: async ({ canvas, userEvent }) => {
		const scroller = await canvas.findByRole("group", { name: "Review counts" });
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
	tags: ["!dev", "!autodocs"],
	render: TabStops,
	globals: { viewport: { value: "reflow" } },
	args: { ...Compact.input.args, className: "min-w-lg" },
	play: async ({ canvas, userEvent }) => {
		const scroller = await canvas.findByRole("group", { name: "Review counts" });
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

export const DarkMode = meta.story({
	...Sortable.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
