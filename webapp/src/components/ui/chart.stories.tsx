import { useId, useState, type ComponentProps } from "react";
import {
	Area,
	Bar,
	BarChart,
	CartesianGrid,
	ComposedChart,
	Label as ChartLabel,
	Line,
	Pie,
	PieChart,
	XAxis,
	YAxis,
} from "recharts";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	ChartLegend,
	ChartLegendContent,
	ChartTooltip,
	ChartTooltipContent,
	ChartContainer,
	type ChartConfig,
} from "@/components/ui/chart";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { expectNoPageOverflow } from "@/stories/reflow";

const requests = [
	{ day: "Monday", current: 8, previous: 6 },
	{ day: "Tuesday", current: 15, previous: 9 },
	{ day: "Wednesday", current: 12, previous: 14 },
	{ day: "Thursday", current: 18, previous: 11 },
	{ day: "Friday", current: 14, previous: 8 },
	{ day: "Saturday", current: 4, previous: 5 },
	{ day: "Sunday", current: 6, previous: 3 },
];
const comparison = {
	current: { label: "This week", color: "var(--color-chart-1)" },
	previous: { label: "Last week", color: "var(--color-chart-2)" },
} satisfies ChartConfig;

function WeeklyPlot() {
	const gradient = useId();
	return (
		<ComposedChart
			data={requests}
			accessibilityLayer
			title="Review requests by weekday"
			margin={{ left: 0, right: 16, top: 8 }}
		>
			<defs>
				<linearGradient id={gradient} x1="0" x2="0" y1="0" y2="1">
					<stop offset="0%" stopColor="var(--series-current)" stopOpacity={0.24} />
					<stop offset="100%" stopColor="var(--series-current)" stopOpacity={0.01} />
				</linearGradient>
			</defs>
			<CartesianGrid vertical={false} />
			<XAxis
				dataKey="day"
				tickLine={false}
				axisLine={false}
				tickMargin={8}
				tickFormatter={(day: string) => day.slice(0, 3)}
			/>
			<YAxis width={28} tickLine={false} axisLine={false} allowDecimals={false} />
			<ChartTooltip
				isAnimationActive={false}
				cursor={{ strokeDasharray: "3 3" }}
				content={<ChartTooltipContent />}
			/>
			<ChartLegend content={<ChartLegendContent />} />
			<Area
				dataKey="current"
				type="monotone"
				isAnimationActive={false}
				stroke="var(--series-current)"
				strokeWidth={2.5}
				fill={`url(#${gradient})`}
				fillOpacity={1}
				activeDot={{ r: 4 }}
			/>
			<Line
				dataKey="previous"
				type="monotone"
				isAnimationActive={false}
				stroke="var(--series-previous)"
				strokeWidth={2}
				strokeDasharray="5 4"
				dot={false}
			/>
		</ComposedChart>
	);
}

function WeeklyComparison(props: ComponentProps<typeof ChartContainer>) {
	const [view, setView] = useState<"chart" | "table">("chart");
	return (
		<section className="mx-auto max-w-2xl space-y-4">
			<div className="flex flex-wrap items-center justify-between gap-3">
				<div>
					<h2 className="font-semibold">Review requests</h2>
					<p className="text-sm text-muted-foreground">Daily totals for the workspace</p>
				</div>
				<SegmentedControl<"chart" | "table">
					aria-label="View requests"
					value={view}
					onValueChange={(next) => setView(next ?? "chart")}
				>
					<SegmentedControlItem value="chart">Chart</SegmentedControlItem>
					<SegmentedControlItem value="table">Table</SegmentedControlItem>
				</SegmentedControl>
			</div>
			{view === "chart" ? (
				<ChartContainer {...props} />
			) : (
				<Table aria-label="Review requests by weekday">
					<TableHeader>
						<TableRow variant="static">
							<TableHead scope="col">Day</TableHead>
							<TableHead numeric scope="col">
								{comparison.current.label}
							</TableHead>
							<TableHead numeric scope="col">
								{comparison.previous.label}
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{requests.map(({ day, current, previous }) => (
							<TableRow variant="static" key={day}>
								<TableHead scope="row">{day}</TableHead>
								<TableCell numeric>{current}</TableCell>
								<TableCell numeric>{previous}</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			)}
		</section>
	);
}

const meta = preview.meta({
	component: ChartContainer,
	subcomponents: { ChartLegend, ChartLegendContent, ChartTooltip, ChartTooltipContent },
	parameters: { layout: "padded", controls: { exclude: ["role"] } },
	args: {
		role: "figure",
		"aria-label": "Daily review requests for this week and last week",
		className: "aspect-auto h-64 w-full",
		config: comparison,
		children: <WeeklyPlot />,
	},
	render: (args) => <WeeklyComparison {...args} />,
});

/** A solid area shows the current week. A dashed line marks the comparison. Focus the plot and use the arrow keys to inspect both values. */
export const Default = meta.story({
	parameters: { controls: { include: ["className"] } },
	argTypes: {
		className: {
			name: "Plot height",
			control: {
				type: "inline-radio",
				labels: {
					"aspect-auto h-48 w-full": "Compact",
					"aspect-auto h-64 w-full": "Default",
					"aspect-auto h-80 w-full": "Tall",
				},
			},
			options: ["aspect-auto h-48 w-full", "aspect-auto h-64 w-full", "aspect-auto h-80 w-full"],
		},
	},
});

export const Keyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		const plot = await canvas.findByRole("application");
		await userEvent.tab();
		await userEvent.tab();
		await expect(plot).toHaveFocus();
		const colors = getComputedStyle(plot);
		await expect(colors.getPropertyValue("--series-current")).toBe(
			colors.getPropertyValue("--color-chart-1"),
		);
		await expect(colors.getPropertyValue("--series-previous")).toBe(
			colors.getPropertyValue("--color-chart-2"),
		);
		await expect(colors.getPropertyValue("--series-current")).not.toBe(
			colors.getPropertyValue("--series-previous"),
		);
		await expect(getComputedStyle(plot).outlineStyle).not.toBe("none");
		await expect(await canvas.findByRole("status")).toHaveTextContent("Monday");
		await userEvent.keyboard("{ArrowRight}");
		const tip = await canvas.findByText("Tuesday");
		await expect(tip).toBeVisible();
		const status = canvas.getByRole("status");
		await expect(status).toHaveTextContent("This week15");
		await expect(status).toHaveTextContent("Last week9");
		await userEvent.keyboard("{Escape}");
	},
});

/** The same rows supply the chart and its table. Switching views keeps focus on the choice. */
export const DataAlternative = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Table" }));
		const table = canvas.getByRole("table", { name: "Review requests by weekday" });
		const row = within(table).getByRole("row", { name: "Tuesday 15 9" });
		await expect(row).toBeVisible();
		await expectNoPageOverflow();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(await canvas.findByRole("application")).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "Chart" })).toHaveFocus();
		await expectNoPageOverflow();
	},
});

const latency = [
	{ week: 1, seconds: 4 },
	{ week: 2, seconds: 7 },
	{ week: 3, seconds: 0 },
	{ week: 4, seconds: 5 },
	{ week: 5, seconds: 3 },
];

/** Bars start at zero. The third week is present even though no time was spent waiting. */
export const WeeklyWait = meta.story({
	args: {
		config: { seconds: { label: "Wait", color: "var(--color-chart-2)" } },
		"aria-label": "Time spent waiting for a runner, in seconds by week",
	},
	render: (args) => (
		<figure className="mx-auto max-w-lg space-y-2">
			<figcaption className="font-semibold">Time waiting for a runner</figcaption>
			<ChartContainer {...args}>
				<BarChart data={latency} accessibilityLayer title="Time waiting for a runner by week">
					<CartesianGrid vertical={false} />
					<XAxis
						dataKey="week"
						tickFormatter={(week: number) => `W${week}`}
						axisLine={false}
						tickLine={false}
					/>
					<YAxis width={32} unit="s" axisLine={false} tickLine={false} />
					<ChartTooltip
						isAnimationActive={false}
						labelFormatter={(week) => <>Week {week}</>}
						content={<ChartTooltipContent indicator="line" />}
					/>
					<Bar
						dataKey="seconds"
						fill="var(--series-seconds)"
						radius={[4, 4, 0, 0]}
						maxBarSize={32}
						unit=" s"
						isAnimationActive={false}
					/>
				</BarChart>
			</ChartContainer>
			<p className="text-sm text-muted-foreground">
				Weekly totals in seconds, oldest first — {latency.map(({ seconds }) => seconds).join(", ")}.
			</p>
		</figure>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(await canvas.findByRole("status")).toHaveTextContent("Week 1");
		await userEvent.keyboard("{ArrowRight}{ArrowRight}");
		await expect(await canvas.findByText("Week 3")).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent("0 s");
		await userEvent.keyboard("{Escape}");
	},
});

const files = [
	{ name: "Source", count: 18, fill: "var(--color-chart-1)" },
	{ name: "Tests", count: 9, fill: "var(--color-chart-2)" },
	{ name: "Docs", count: 5, fill: "var(--color-chart-3)" },
];
const totalFiles = files.reduce((sum, file) => sum + file.count, 0);

/** Use a ring for a share of a known total. Keep the counts visible beside the plot. */
export const ChangedFiles = meta.story({
	args: {
		config: {},
		"aria-label": `${totalFiles} files changed`,
		className: "size-44 shrink-0",
	},
	render: (args) => (
		<figure className="mx-auto flex max-w-sm flex-wrap items-center justify-center gap-6">
			<ChartContainer {...args}>
				<PieChart title="Changed files" accessibilityLayer>
					<Pie
						data={files}
						dataKey="count"
						nameKey="name"
						startAngle={90}
						endAngle={-270}
						innerRadius="76%"
						outerRadius="98%"
						cornerRadius={4}
						paddingAngle={3}
						stroke="none"
						isAnimationActive={false}
					>
						<ChartLabel
							position="center"
							value={totalFiles}
							className="fill-foreground text-3xl type-display"
						/>
					</Pie>
					<ChartTooltip isAnimationActive={false} content={<ChartTooltipContent hideLabel />} />
				</PieChart>
			</ChartContainer>
			<figcaption className="min-w-32 flex-1 space-y-3">
				<h2 className="font-semibold">Changed files</h2>
				<dl className="space-y-2 text-sm">
					{files.map(({ name, count, fill }) => (
						<div key={name} className="flex justify-between gap-4">
							<dt className="flex items-center gap-2 text-muted-foreground">
								<span className="size-2 rounded-xs bg-(--series)" style={{ "--series": fill }} />
								{name}
							</dt>
							<dd className="font-medium tabular-nums">{count}</dd>
						</div>
					))}
				</dl>
			</figcaption>
		</figure>
	),
});

export const DarkMode = meta.story({
	...Keyboard.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
