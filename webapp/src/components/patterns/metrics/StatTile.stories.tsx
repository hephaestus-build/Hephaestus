import { GitPullRequestIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { precedes } from "@/test/dom";

import { Skeleton } from "@/components/ui/skeleton";

import { StatTile, StatTileSkeleton } from "./StatTile";

/**
 * Your activity and Workspace practices use this tile for a title, an icon, a count and its unit.
 * Each page's stories show what goes below the count. These stories cover the tile's own states.
 */
const meta = preview.meta({
	component: StatTile,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="w-72">
				<Story />
			</div>
		),
	],
	args: {
		icon: <GitPullRequestIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />,
		title: "Pieces of work reviewed",
		value: 17,
		qualifier: "in the last 30 days",
		children: <p className="text-sm text-muted-foreground">Typical range: 11 to 21</p>,
	},
});

export const Default = meta.story();

/** A tile with nothing behind it: `variant="muted"` mutes the figure with the card. */
export const Muted = meta.story({ args: { variant: "muted", value: 0, children: undefined } });

/** A comparison with the period before, under the figure and above the page's content. */
export const WithDetail = meta.story({
	args: {
		detail: <p className="text-xs text-muted-foreground">4 more than the 30 days before</p>,
	},
	play: async ({ canvas }) => {
		const detail = canvas.getByText("4 more than the 30 days before");
		await expect(detail).toBeVisible();
		// Read in order: the figure, its comparison, then what the page shows under it.
		await expect(precedes(canvas.getByText("17"), detail)).toBe(true);
		await expect(precedes(detail, canvas.getByText("Typical range: 11 to 21"))).toBe(true);
	},
});

/** `StatTileSkeleton`, with `children` as the page's content in its loading shape. */
export const Loading = meta.story({
	args: { children: <Skeleton className="h-16 w-full" /> },
	render: (args) => <StatTileSkeleton>{args.children}</StatTileSkeleton>,
	play: async ({ canvasElement }) => {
		// The shape alone, hidden from assistive technology: the page says once that it is loading.
		await expect(canvasElement.querySelector('[data-slot="card"]')).toHaveAttribute(
			"aria-hidden",
			"true",
		);
	},
});
