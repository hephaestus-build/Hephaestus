import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Skeleton } from "@/components/ui/skeleton";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Skeleton,
	tags: ["autodocs"],
	globals: { viewport: { value: "reflow" } },
});

export const LoadingReviewList = meta.story({
	render: (args) => (
		<section aria-label="Recent reviews" aria-busy="true">
			<ul className="grid gap-2" aria-hidden="true">
				<li>
					<Skeleton {...args} className="h-12 w-full" />
				</li>
				<li>
					<Skeleton {...args} className="h-12 w-full" />
				</li>
			</ul>
		</section>
	),
	play: async ({ canvas }) => {
		const region = canvas.getByRole("region", { name: "Recent reviews", busy: true });
		const placeholders = region.querySelectorAll('[data-slot="skeleton"]');
		const reducesMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
		await expect(placeholders).toHaveLength(2);
		await expect(canvas.getByRole("list", { hidden: true })).toHaveAttribute("aria-hidden", "true");
		await expect(canvas.queryByRole("list")).toBeNull();
		for (const shape of placeholders) {
			await expect(shape).toBeVisible();
			await expect(getComputedStyle(shape).animationName).toBe(reducesMotion ? "none" : "pulse");
		}
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...LoadingReviewList.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
