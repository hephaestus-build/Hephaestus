import { Bar, BarChart } from "recharts";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ChartContainer } from "@/components/ui/chart";
import { expectNoPageOverflow } from "@/stories/reflow";

const reviews = [
	{ day: "Monday", count: 2 },
	{ day: "Tuesday", count: 4 },
];

const meta = preview.meta({
	component: ChartContainer,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	tags: ["autodocs"],
	args: {
		role: "figure",
		id: "reviews",
		"aria-labelledby": "reviews-heading",
		"aria-describedby": "reviews-data",
		config: { count: { label: "Reviews", color: "var(--color-chart-1)" } },
		children: (
			<BarChart data={reviews} accessibilityLayer={false}>
				<Bar dataKey="count" fill="var(--color-chart-1)" />
			</BarChart>
		),
	},
	render: (args) => (
		<>
			<h2 id="reviews-heading">Reviews by day</h2>
			<ChartContainer {...args} />
			<p id="reviews-data">Monday: 2 reviews. Tuesday: 4 reviews.</p>
		</>
	),
});

export const DataAlternative = meta.story({
	play: async ({ canvas }) => {
		const figure = canvas.getByRole("figure", { name: "Reviews by day" });
		await expect(figure).toHaveAttribute("data-chart", "chart-reviews");
		await expect(figure).toHaveAccessibleDescription("Monday: 2 reviews. Tuesday: 4 reviews.");
		await expect(canvas.getByText("Monday: 2 reviews. Tuesday: 4 reviews.")).toBeVisible();
		await expectNoPageOverflow();
	},
});
