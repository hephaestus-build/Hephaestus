import type { ComponentProps } from "react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	expectNoPageOverflow,
	expectTableFitsItsScroller,
	expectTablesScrollInPlace,
} from "@/stories/reflow";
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
	TableSkeleton,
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
		TableSkeleton,
	},
	parameters: { layout: "padded" },

	args: { bordered: false },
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

const loadingColumns = ["w-32", { width: "w-12", numeric: true }];
const loadingHeader = (
	<TableHeader>
		<TableRow variant="static">
			<TableHead scope="col">Project</TableHead>
			<TableHead scope="col" numeric>
				Reviews
			</TableHead>
		</TableRow>
	</TableHeader>
);

/** Keep the header accessible while the first rows load. */
export const Loading = meta.story({
	args: {
		"aria-label": "Review counts",
		"aria-busy": true,
		bordered: true,
		children: (
			<>
				{loadingHeader}
				<TableSkeleton columns={loadingColumns} rows={3} />
			</>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("row")).toHaveLength(1);
		await expect(canvas.getAllByRole("columnheader")).toHaveLength(2);
		await expect(canvas.getByRole("table").querySelectorAll("[data-slot=skeleton]")).toHaveLength(
			6,
		);
	},
});

/** Show the next page below the existing rows. Use two lines when each cell has secondary text. */
export const LoadingMore = meta.story({
	args: {
		"aria-label": "Review counts",
		"aria-busy": true,
		bordered: true,
		children: (
			<>
				{loadingHeader}
				<TableBody>
					<TableRow variant="static">
						<TableHead scope="row" variant="body">
							Atlas<div className="text-xs text-muted-foreground">Web client</div>
						</TableHead>
						<TableCell numeric>
							12<div className="text-xs text-muted-foreground">This week</div>
						</TableCell>
					</TableRow>
				</TableBody>
				<TableSkeleton columns={loadingColumns} rows={2} lines={2} continues />
			</>
		),
	},
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table");
		await expect(canvas.getAllByRole("row")).toHaveLength(2);
		await expect(table.querySelectorAll("[data-slot=skeleton]")).toHaveLength(8);
		await expect(table.querySelectorAll("tbody tr")).toHaveLength(3);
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
						<TableHead scope="col" numeric>
							Reviews
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					<TableRow variant="static">
						<TableHead scope="row" variant="body">
							Pull requests
						</TableHead>
						<TableCell numeric>12</TableCell>
					</TableRow>
					<TableRow variant="static">
						<TableHead scope="row" variant="body">
							Issues
						</TableHead>
						<TableCell numeric>4</TableCell>
					</TableRow>
				</TableBody>
			</>
		),
	},
});

const onSort = fn();

/** On a phone each person is one block. The sort buttons stay above the rows, and the other headings become labels. */
export const Stacked = meta.story({
	args: {
		"aria-label": "People",
		bordered: true,
		stacked: true,
		children: (
			<>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col" sort={{ direction: "asc", onToggle: onSort }}>
							Name
						</TableHead>
						<TableHead scope="col">Email</TableHead>
						<TableHead scope="col">Role</TableHead>
						<TableHead scope="col">
							<span className="sr-only">Actions</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{["Ada Lovelace", "Wilhelmine Donaudampfschifffahrt"].map((name) => (
						<TableRow key={name}>
							<TableHead scope="row" variant="body" className="align-middle">
								{name}
							</TableHead>
							<TableCell label="Email">
								{name.toLowerCase().replace(" ", ".")}@engineering.example.com
							</TableCell>
							<TableCell label="Role">Member</TableCell>
							<TableCell actions>
								<Button size="sm" variant="outline" aria-label={`Edit ${name}`}>
									Edit
								</Button>
							</TableCell>
						</TableRow>
					))}
				</TableBody>
			</>
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expectTableFitsItsScroller(table);
		const heading = canvas.getByRole("rowheader", { name: "Ada Lovelace" });
		const edit = canvas.getByRole("button", { name: "Edit Ada Lovelace" });
		await expect(edit.getBoundingClientRect().top).toBeLessThan(
			heading.getBoundingClientRect().bottom,
		);
		const role = canvas.getAllByRole("cell", { name: "Member" })[0];
		await expect(role?.getBoundingClientRect().top).toBeGreaterThan(
			heading.getBoundingClientRect().bottom,
		);
		await expect(canvas.getAllByRole("columnheader")).toHaveLength(4);
		await userEvent.click(canvas.getByRole("button", { name: "Name" }));
		await expect(onSort).toHaveBeenCalledOnce();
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
		const scroller = canvas.getByRole("table").parentElement;
		if (scroller && CSS.supports("animation-timeline: scroll()")) {
			await waitFor(async () => expect(getComputedStyle(scroller).maskImage).not.toBe("none"));
			canvas.getByRole("button", { name: "Appoint owner" }).focus();
			await expect(getComputedStyle(scroller).maskImage).toBe("none");
		}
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
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
