import { CopyIcon, FilterIcon, PanelRightOpenIcon, PrinterIcon } from "lucide-react";
import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { GitHubIcon } from "@/stories/tool-marks";

import { LevelActions } from "./LevelActions";

const GITHUB = { name: "GitHub", mark: GitHubIcon };
const copyLink = fn();

const meta = preview.meta({
	component: LevelActions,
	parameters: { docs: isolatedDocs },
	args: {
		tool: { ...GITHUB, href: "https://github.example/tidewater-project/tidewater/pull/775" },
		actions: [
			{ label: "Copy link", icon: CopyIcon, onSelect: copyLink },
			{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
			{ label: "Show only this repository", icon: FilterIcon, render: <a href="#where" /> },
		],
	},
	argTypes: { tool: { control: false }, actions: { control: false } },
	// The actions read the width of the header that holds them, so the story gives them one.
	decorators: [
		(Story) => (
			<div className="@container w-2xl max-w-full">
				<div className="flex items-center justify-end gap-1">
					<Story />
				</div>
			</div>
		),
	],
});

/** A wide header: the tool's link in words, the first two actions as buttons, the rest in a menu. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const tool = canvas.getByRole("link", { name: /^Open in GitHub/u });
		await expect(tool).toHaveAttribute("target", "_blank");
		await expect(tool).toHaveAttribute("rel", "noopener noreferrer");
		await userEvent.click(canvas.getByRole("button", { name: "Copy link" }));
		await expect(copyLink).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("link", { name: "Open as page" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "More actions" }));
		const rest = await screen.findAllByRole("menuitem");
		await expect(rest.map((item) => item.textContent)).toEqual(["Show only this repository"]);
	},
});

/** Two actions need no menu. */
export const TwoActions = meta.story({
	args: {
		actions: [
			{ label: "Copy link", icon: CopyIcon, onSelect: copyLink },
			{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Copy link" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "More actions" })).toBeNull();
	},
});

/** A level whose record has no address in a tool, such as a list. */
export const WithoutATool = meta.story({
	args: { tool: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /^Open in/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Copy link" })).toBeVisible();
	},
});

/** A part has one action: the same place in its tool. */
export const ToolOnly = meta.story({
	args: { actions: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Open in GitHub/u })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "More actions" })).toBeNull();
	},
});

/** The menu holds what the row has no room for, however much that is. */
export const ManyActions = meta.story({
	args: {
		actions: [
			{ label: "Copy link", icon: CopyIcon, onSelect: copyLink },
			{ label: "Open as page", icon: PanelRightOpenIcon, render: <a href="#page" /> },
			{ label: "Show only this repository", icon: FilterIcon, render: <a href="#where" /> },
			{ label: "Show as table", icon: CopyIcon, onSelect: copyLink },
			{ label: "Print", icon: PrinterIcon, onSelect: copyLink },
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "More actions" }));
		await expect(await screen.findAllByRole("menuitem")).toHaveLength(3);
	},
});

/**
 * A narrow header: the tool's link stays as its mark, and one menu holds every other action in the
 * same order.
 */
export const Narrow = meta.story({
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
		await expect(canvas.getByRole("link", { name: /^Open in GitHub/u })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy link" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "More actions" }));
		const all = await screen.findAllByRole("menuitem");
		await expectSettledVisible(all[0] ?? document.body);
		await expect(all.map((item) => item.textContent)).toEqual([
			"Copy link",
			"Open as page",
			"Show only this repository",
		]);
	},
});
