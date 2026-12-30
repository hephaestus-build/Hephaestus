import { expect, fn, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { GitHubIcon } from "@/stories/tool-marks";

import { LevelActions } from "./LevelActions";

const showOnly = fn();

const meta = preview.meta({
	component: LevelActions,
	parameters: { docs: isolatedDocs },
	args: {
		work: <a href="#work" />,
		only: { kind: "team", onSelect: showOnly },
		tool: {
			name: "GitHub",
			mark: GitHubIcon,
			href: "https://github.example/orgs/tidewater-project/teams/ingest",
		},
	},
	argTypes: {
		work: { control: false },
		table: { control: false },
		only: { control: false },
		tool: { control: false },
		page: { control: false },
	},
	// The actions read the width of the header that holds them, so the story gives them one.
	decorators: [
		(Story) => (
			<div className="@container w-3xl max-w-full">
				<div className="flex items-center justify-end gap-1">
					<Story />
				</div>
			</div>
		),
	],
});

/** A place in a wide header: its work, the filter of the list under the level, and the tool. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const work = canvas.getByRole("link", { name: "Work" });
		await expect(work).toHaveTextContent("Work");
		const tool = canvas.getByRole("link", { name: /^Open in GitHub/u });
		await expect(tool).toHaveAttribute("target", "_blank");
		await expect(tool).toHaveAttribute("rel", "noopener noreferrer");
		const only = canvas.getByRole("button", { name: "Show only this team" });
		await expect(work.compareDocumentPosition(only)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(only.compareDocumentPosition(tool)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await userEvent.click(only);
		await expect(showOnly).toHaveBeenCalledOnce();
	},
});

/** A person has work and a page, and no single address in a tool. */
export const Person = meta.story({
	args: {
		work: <a href="#work" />,
		only: undefined,
		tool: undefined,
		page: <a href="#page" />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Work" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open as page" })).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /^Open in/u })).toBeNull();
	},
});

/** A list of work has one action: the same work in the table, with the filters of the list. */
export const List = meta.story({
	args: { work: undefined, only: undefined, tool: undefined, table: <a href="#table" /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Show in table" })).toHaveAttribute(
			"href",
			"#table",
		);
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});

/** An item has its page. Its own header in the body holds the link to the tool. */
export const PageOnly = meta.story({
	args: { work: undefined, only: undefined, tool: undefined, page: <a href="#page" /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open as page" })).toBeVisible();
	},
});

/** A part has one action: the same place in its tool. */
export const ToolOnly = meta.story({
	args: { work: undefined, only: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Open in GitHub/u })).toBeVisible();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});

/** A narrow header shows the icons in the same order. Each icon has its words as its name. */
export const Narrow = meta.story({
	args: { table: <a href="#table" />, page: <a href="#page" /> },
	decorators: [
		(Story) => (
			<div className="@container w-80 max-w-full">
				<div className="flex items-center justify-end gap-1">
					<Story />
				</div>
			</div>
		),
	],
	play: async ({ canvas }) => {
		const tool = canvas.getByRole("link", { name: /^Open in GitHub \(opens in a new tab\)/u });
		await expect(tool).not.toHaveTextContent("Open in GitHub");
		const only = canvas.getByRole("button", { name: "Show only this team" });
		const table = canvas.getByRole("link", { name: "Show in table" });
		await expect(table.compareDocumentPosition(only)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(canvas.getByRole("link", { name: "Work" }).compareDocumentPosition(table)).toBe(
			Node.DOCUMENT_POSITION_FOLLOWING,
		);
		await expect(canvas.getByRole("link", { name: "Open as page" })).toBeVisible();
		await userEvent.hover(tool);
		await expect(await canvas.findByRole("tooltip")).toHaveTextContent("Open in GitHub");
	},
});
