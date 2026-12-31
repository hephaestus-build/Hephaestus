import { BookMarkedIcon, BuildingIcon, HashIcon } from "lucide-react";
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
import { GitHubIcon } from "@/stories/tool-marks";

import { StructureRow } from "./StructureRow";

const meta = preview.meta({
	component: StructureRow,
	parameters: { layout: "padded" },
	args: {
		structure: { name: "ingest", icon: BookMarkedIcon },
		link: <a href="#structure" />,
		detail: "Repository · tidewater",
	},
	// The cell stands in a table with a column list, as on the pages: the widths hold and the name cuts.
	decorators: [
		(Story) => (
			<Table
				aria-label="Repositories"
				columns={[null, "6rem"]}
				rowHeight="two-lines"
				className="min-w-64"
				containerClassName="max-w-md"
			>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col">Repository</TableHead>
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
						<TableCell numeric>12</TableCell>
					</TableRow>
				</TableBody>
			</Table>
		),
	],
});

/** Something without a picture of its own shows the icon of its kind. The name opens it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "ingest" })).toHaveAttribute(
			"href",
			"#structure",
		);
		await expect(canvas.getByText("Repository · tidewater")).toBeVisible();
	},
});

/** An organization shows its own picture with the tool's mark on the corner. */
export const WithPicture = meta.story({
	args: {
		structure: {
			name: "Tidewater",
			icon: BuildingIcon,
			mark: GitHubIcon,
			avatarUrl: storyAvatar(7),
		},
		detail: "Organization",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Tidewater" })).toBeVisible();
	},
});

/** What the reader cannot open is text. */
export const NotALink = meta.story({
	args: {
		structure: { name: "release-captains", icon: HashIcon },
		link: undefined,
		detail: "Channel",
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.getByText("release-captains")).toBeVisible();
	},
});

/** A long path cuts at the cell's edge, and the row keeps its height. */
export const LongName = meta.story({
	args: {
		structure: {
			name: "course-ws26-team-03-realtime-collaboration-and-offline-synchronisation",
			icon: BookMarkedIcon,
		},
		detail: "Project · course/ws26/teams/advanced-topics-in-distributed-systems",
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const name = canvas.getByRole("link");
		await expect(name.scrollWidth).toBeGreaterThan(name.clientWidth);
		await expect(canvas.getByRole("row", { name: /course-ws26/u })).toHaveStyle({ height: "52px" });
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
