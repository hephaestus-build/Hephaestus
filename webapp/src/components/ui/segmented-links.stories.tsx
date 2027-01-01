import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { SegmentedLink, SegmentedLinks } from "@/components/ui/segmented-links";

const meta = preview.meta({
	component: SegmentedLinks,
	subcomponents: { SegmentedLink },
	parameters: { layout: "padded" },
	render: () => (
		<div className="flex items-center gap-2">
			<span id="group-by" className="text-sm text-muted-foreground">
				Group by
			</span>
			<SegmentedLinks aria-labelledby="group-by" currentId="person">
				<SegmentedLink itemId="person" render={<a href="?group=person" />}>
					Person
				</SegmentedLink>
				<SegmentedLink itemId="type" render={<a href="?group=type" />}>
					Type
				</SegmentedLink>
				<SegmentedLink itemId="place" render={<a href="?group=place" />}>
					Repository
				</SegmentedLink>
			</SegmentedLinks>
		</div>
	),
});

/**
 * Views that each have an address are links in a navigation landmark. The current view has the
 * look of the checked choice, and each link opens in a new tab like any other link.
 */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const nav = canvas.getByRole("navigation", { name: "Group by" });
		await expect(nav).toBeVisible();
		const current = canvas.getByRole("link", { name: "Person", current: "page" });
		const other = canvas.getByRole("link", { name: "Type" });
		await expect(other).toHaveAttribute("href", "?group=type");
		await expect(other).not.toHaveAttribute("aria-current");
		// Each link is a tab stop of its own: a link has no roving focus.
		await userEvent.tab();
		await expect(current).toHaveFocus();
		await userEvent.tab();
		await expect(other).toHaveFocus();
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});
