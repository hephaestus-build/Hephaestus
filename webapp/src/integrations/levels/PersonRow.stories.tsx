import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PersonRow } from "./PersonRow";

const LONG_NAME =
	"Annelise-Katharina Maria Theresia von Hohenberg-Schönau zu Lichtenfels und Wartenberg-Roth";

const meta = preview.meta({
	component: PersonRow,
	parameters: { layout: "padded" },
	args: {
		person: { name: "Ilse Brandvold", avatarUrl: storyAvatar(1) },
		link: <a href="#person" />,
		detail: "ilse-brandvold · @ilse",
	},
	// The cell stands in a table with a column list, as on the pages: the widths hold and the name cuts.
	decorators: [
		(Story) => (
			<Table
				aria-label="People"
				columns={[null, "6rem"]}
				rowHeight="two-lines"
				className="min-w-64"
				containerClassName="max-w-md"
			>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col">Person</TableHead>
						<TableHead scope="col" numeric>
							Open work
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					<TableRow>
						<TableHead scope="row" variant="body">
							<Story />
						</TableHead>
						<TableCell numeric>4</TableCell>
					</TableRow>
				</TableBody>
			</Table>
		),
	],
});

/** The name opens the person. The accounts stand on one line under it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Ilse Brandvold" })).toHaveAttribute(
			"href",
			"#person",
		);
		await expect(canvas.getByText("ilse-brandvold · @ilse")).toBeVisible();
		// Namesakes differ by their accounts, which describe the link.
		await expect(canvas.getByRole("link", { name: "Ilse Brandvold" })).toHaveAccessibleDescription(
			"ilse-brandvold · @ilse",
		);
	},
});

/** The reader's own row says so after the name, inside the link. */
export const You = meta.story({
	args: { isYou: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Ilse Brandvold (you)" })).toBeVisible();
	},
});

/** A person the reader cannot open is text, with initials where no picture exists. */
export const NotALink = meta.story({
	args: { person: { name: "Ilse Brandvold" }, link: undefined, detail: "Bot" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.getByText("Ilse Brandvold")).toBeVisible();
		await expect(canvas.getByText("IB")).toBeVisible();
	},
});

/** Without a line under the name, the row keeps its height. */
export const NameOnly = meta.story({
	args: { detail: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("row", { name: /Ilse Brandvold/u })).toHaveStyle({
			height: "52px",
		});
	},
});

/** A long name and a long account line cut at the cell's edge. The figure column does not move. */
export const LongName = meta.story({
	args: {
		person: { name: LONG_NAME, avatarUrl: storyAvatar(2) },
		detail:
			"annelise-katharina-von-hohenberg-schoenau · @annelise.hohenberg · annelise@example.edu",
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const name = canvas.getByRole("link", { name: LONG_NAME });
		await expect(name.scrollWidth).toBeGreaterThan(name.clientWidth);
		await expect(canvas.getByRole("row", { name: new RegExp(LONG_NAME, "u") })).toHaveStyle({
			height: "52px",
		});
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
