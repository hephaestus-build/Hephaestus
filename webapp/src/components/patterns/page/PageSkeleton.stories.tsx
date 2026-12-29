import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageSkeleton, PageHeaderSkeleton } from "./PageSkeleton";

/**
 * Shown by the router while a guarded page checks the session, after its one-second pending delay.
 * The shape of a page header and one section, not a spinner in a fixed box, so the page that follows
 * does not jump.
 */
const meta = preview.meta({
	component: PageSkeleton,
	parameters: { layout: "fullscreen" },
	subcomponents: { PageHeaderSkeleton },
	decorators: [withStandardPage],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// The text arrives one frame after the live region, so the region announces it.
		await waitFor(async () => {
			await expect(canvas.getByRole("status")).toHaveTextContent("Loading page…");
		});
		// Nothing stands in for the page's real heading.
		await expect(canvas.queryByRole("heading")).not.toBeInTheDocument();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const OnAPhone = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
