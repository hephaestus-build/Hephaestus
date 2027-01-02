import { useState } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Waterfall } from "@/components/ui/waterfall";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Waterfall,
	parameters: { layout: "padded" },
	argTypes: { locale: { control: "select", options: ["en-US", "fr-FR", "de-DE", "ar-EG"] } },

	args: {
		"aria-label": "Page load",
		locale: "en-US",
		items: [
			{
				value: "page",
				label: "Page",
				start: 0,
				duration: 960,
				children: [
					{ value: "html", label: "HTML", start: 0, duration: 174 },
					{ value: "fonts", label: "Fonts", start: 192, duration: 510 },
					{ value: "css", label: "Styles", start: 192, duration: 206 },
				],
			},
			{ value: "paint", label: "Paint", start: 960, duration: 36 },
		],
		onValueChange: fn(),
	},
});

/** Read each bar against the same scale. Fonts and styles start together. */
export const Default = meta.story({
	args: { defaultExpanded: ["page"] },
});

export const Keyboard = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("treegrid", { name: "Page load" })).toBeVisible();
		await expect(canvas.getAllByRole("row")).toHaveLength(3);
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}{ArrowDown}{Enter}");
		await expect(canvas.getByRole("row", { name: /HTML/u })).toHaveFocus();
		await expect(args.onValueChange).toHaveBeenLastCalledWith("html", expect.anything());
		await userEvent.keyboard("{ArrowLeft}{ArrowLeft}");
		await expect(canvas.getAllByRole("row")).toHaveLength(3);
		await expectNoPageOverflow();
	},
});

/** Zoom to the overlapping requests. The labels show total durations. */
export const Zoom = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { range: [190, 400], defaultExpanded: ["page"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("510ms")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	args: { defaultExpanded: ["page"], defaultValue: "fonts" },
	globals: { theme: "dark" },
});

/** A trace that still runs. The dark parts of a bar are work, and the light parts are waiting. A step that has not started has no bar. */
export const Running = meta.story({
	args: {
		"aria-label": "Review run",
		spanLabel: "Step",
		defaultExpanded: ["checks"],
		items: [
			{ value: "read", label: "Read the work", note: "14 files", start: 0, duration: 4000 },
			{
				value: "checks",
				label: "Check practices",
				note: "1 of 3",
				start: 4000,
				duration: 9000,
				running: true,
				children: [
					{
						value: "tests",
						label: "Test the failure path",
						tone: "warning",
						start: 4000,
						duration: 6000,
						segments: [
							{ start: 4500, duration: 2000 },
							{ start: 8000, duration: 1500 },
						],
					},
					{
						value: "names",
						label: "Name methods clearly",
						start: 4000,
						duration: 9000,
						running: true,
					},
					{ value: "access", label: "Check access", start: 0, duration: 0, pending: true },
				],
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Step" })).toBeVisible();
		await expect(canvas.getByRole("rowheader", { name: /Check practices 1 of 3/u })).toBeVisible();
		await expect(canvas.getByRole("row", { name: /Check access/u })).not.toHaveTextContent("ms");
		// A bar claims no time that the span does not have yet.
		await expect(
			within(canvas.getByRole("row", { name: /Check access/u })).getByRole("gridcell", {
				name: "Not started",
			}),
		).toBeVisible();
		await expect(
			within(canvas.getByRole("row", { name: /Check practices/u })).getByRole("gridcell", {
				name: "Started at 4,000ms, still running after 9,000ms",
			}),
		).toBeVisible();
	},
});

const calls = [
	{ value: "context", label: "Read context", start: 0, duration: 190 },
	{ value: "generate", label: "Generate answer", start: 190, duration: 12_345 },
	{ value: "record", label: "Save message", start: 12_535, duration: 70 },
];

function TraceInspector({ locale }: { locale?: string }) {
	const [selected, setSelected] = useState<string | null>("generate");
	const [range, setRange] = useState<[number, number]>();
	const call = calls.find((item) => item.value === selected);
	return (
		<div className="grid w-full max-w-3xl gap-5">
			<Waterfall
				aria-label="Answer trace"
				locale={locale}
				items={calls}
				value={selected}
				onValueChange={setSelected}
				range={range}
			/>
			<section
				aria-label="Span details"
				className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-4 text-sm"
			>
				<div role="status" className="space-y-1">
					{call ? (
						<>
							<h3 className="font-medium">{call.label}</h3>
							<p className="text-muted-foreground tabular-nums">
								Starts at {call.start} ms · Ends at {call.start + call.duration} ms
							</p>
						</>
					) : (
						"Select a span for its timing."
					)}
				</div>
				<Button
					variant="outline"
					size="sm"
					disabled={!call && !range}
					onClick={() => {
						if (range) {
							setRange(undefined);
						} else if (call) {
							setRange([call.start, call.start + call.duration]);
						}
					}}
				>
					{range ? "Show full trace" : "Zoom to span"}
				</Button>
			</section>
		</div>
	);
}

/** Choose a span and zoom to its interval. The detail panel follows selection while the time range stays fixed. */
export const InspectTrace = meta.story({
	render: ({ locale }) => <TraceInspector locale={locale} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("columnheader", { name: "Time" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Duration" })).toBeVisible();
		await expect(canvas.getByText("12,345ms")).toBeVisible();
		await expect(canvas.getByRole("gridcell", { name: /lasts 12,345ms/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("rowheader", { name: "Save message" }));
		await expect(canvas.getByRole("status")).toHaveTextContent("Starts at 12535 ms");
		const bar = canvas.getByRole("row", { name: /Save message/u });
		await expect(bar).toHaveAttribute("aria-selected", "true");
		await userEvent.click(canvas.getByRole("button", { name: "Zoom to span" }));
		await expect(getComputedStyle(bar).getPropertyValue("--waterfall-size")).toBe("100%");
		await userEvent.click(canvas.getByRole("button", { name: "Show full trace" }));
		await expect(getComputedStyle(bar).getPropertyValue("--waterfall-size")).toBe("0.5553%");
		await expectNoPageOverflow();
	},
});
