import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Skeleton,
	args: { className: "h-12 w-full" },
	argTypes: {
		className: {
			options: ["h-8 w-full", "h-12 w-full", "h-16 w-full"],
			control: {
				type: "inline-radio",
				labels: {
					"h-8 w-full": "Compact (2rem)",
					"h-12 w-full": "Default (3rem)",
					"h-16 w-full": "Tall (4rem)",
				},
			},
		},
	},

	globals: { viewport: { value: "reflow" } },
});

export const LoadingReviewList = meta.story({
	render: (args) => (
		<section aria-label="Recent reviews">
			<LoadingRegion label="Loading recent reviews…">
				<ul className="grid gap-2">
					<li>
						<Skeleton {...args} />
					</li>
					<li>
						<Skeleton {...args} />
					</li>
				</ul>
			</LoadingRegion>
		</section>
	),
	play: async ({ canvas }) => {
		const region = canvas.getByRole("region", { name: "Recent reviews" });
		const placeholders = region.querySelectorAll('[data-slot="skeleton"]');
		const reducesMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
		await expect(placeholders).toHaveLength(2);
		await expect(
			canvas.getByRole("list", { hidden: true }).closest('[aria-busy="true"]'),
		).toHaveAttribute("aria-hidden", "true");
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
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
