import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { adapters, GitLabIcon, OutlineIcon, SlackIcon } from "@/stories/tool-marks";

const meta = preview.meta({});

/** Each tool supplies the mark beside its name. */
export const AllMarks = meta.story({
	render: () => (
		<div className="flex flex-wrap gap-6">
			{adapters.map(({ name: label, mark: Icon }) => (
				<div key={label} className="flex w-24 flex-col items-center gap-2">
					<Icon aria-hidden className="size-8" />
					<span className="text-xs text-muted-foreground">{label}</span>
				</div>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("img")).toHaveLength(0);
	},
});

/**
 * A mark beside its provider's name is decoration and stays out of the accessibility tree; a mark
 * standing alone carries an `aria-label` and is announced as an image of that name.
 */
export const Labelled = meta.story({
	render: () => (
		<div className="flex items-center gap-6">
			<span className="flex items-center gap-2 text-sm">
				<GitLabIcon className="size-4" />
				GitLab
			</span>
			<SlackIcon className="size-8" aria-hidden={false} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("img")).toHaveLength(1);
		await expect(canvas.getByRole("img", { name: "Slack" })).toBeVisible();
	},
});

/** The sizes the marks actually ship at: inline in a heading, in an Item media slot, in a button. */
export const Sizes = meta.story({
	render: () => (
		<div className="flex items-end gap-6">
			{["size-3.5", "size-4", "size-5", "size-8"].map((size) => (
				<div key={size} className="flex flex-col items-center gap-2">
					<OutlineIcon className={size} />
					<span className="text-xs text-muted-foreground">{size}</span>
				</div>
			))}
		</div>
	),
});
