import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Meter,
	MeterIndicator,
	MeterLabel,
	MeterSegments,
	MeterTrack,
	MeterValue,
} from "@/components/ui/meter";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Meter,
	subcomponents: { MeterLabel, MeterValue, MeterTrack, MeterIndicator, MeterSegments },
	globals: { viewport: { value: "reflow" } },
	parameters: { controls: { include: ["value", "size"] } },
	args: { value: 40, size: "default", locale: "en-US" },
	argTypes: {
		size: { control: "inline-radio", options: ["default", "sm"] },
		value: { control: { type: "range", min: 0, max: 100, step: 1 } },
	},
	render: (args) => (
		<Meter {...args}>
			<MeterLabel>Storage used</MeterLabel>
			<MeterValue />
			<MeterTrack>
				<MeterIndicator />
			</MeterTrack>
		</Meter>
	),
});

/** The label names the reading. The same percentage appears as text and as the fill. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("meter", { name: "Storage used" });
		await expect(meter).toHaveAttribute("aria-valuenow", "40");
		await expect(meter).toHaveTextContent("40%");
		await expect(
			meter.querySelector<HTMLElement>('[data-slot="meter-indicator"]')?.style.width,
		).toBe("40%");
		await expectNoPageOverflow();
	},
});

/** A meter with no children supplies its own track and takes its name from aria-label. */
export const Empty = meta.story({
	args: { value: 0, "aria-label": "Storage used" },
	render: (args) => <Meter {...args} />,
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("meter", { name: "Storage used" });
		await expect(meter).toHaveAttribute("aria-valuenow", "0");
		await expect(meter.querySelectorAll('[data-slot="meter-track"]')).toHaveLength(1);
		await expect(meter.querySelector('[data-slot="meter-indicator"]')).toBeInTheDocument();
	},
});

/** A full quota reads in gigabytes and announces the limit. */
export const FullQuota = meta.story({
	argTypes: { value: { control: { type: "range", min: 0, max: 20, step: 1 } } },
	args: {
		value: 20,
		max: 20,
		format: { style: "unit", unit: "gigabyte" },
		getValueLabel: (value, { max }) => `${value} of ${max} gigabytes used`,
	},
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("meter", { name: "Storage used" });
		await expect(meter).toHaveTextContent("20 GB");
		await expect(meter).toHaveAttribute("aria-valuemax", "20");
		await expect(meter).toHaveAttribute("aria-valuetext", "20 of 20 gigabytes used");
	},
});

/** A custom track replaces the default fill and keeps one accessible reading. */
export const Segmented = meta.story({
	argTypes: { value: { control: { type: "range", min: 0, max: 3, step: 1 } } },
	args: {
		tone: "success",
		value: 2,
		min: 0,
		max: 3,
		getValueLabel: (value, { max }) => `${value} of ${max} reviews`,
	},
	render: (args) => (
		<Meter {...args}>
			<MeterLabel>Reviews without a finding</MeterLabel>
			<MeterValue>
				{args.value} of {args.max}
			</MeterValue>
			<MeterTrack>
				<MeterSegments />
			</MeterTrack>
		</Meter>
	),
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("meter", { name: "Reviews without a finding" });
		await expect(meter).toHaveAttribute("aria-valuenow", "2");
		await expect(meter).toHaveAttribute("aria-valuetext", "2 of 3 reviews");
		await expect(meter.querySelectorAll('[data-slot="meter-track"]')).toHaveLength(1);
		await expect(meter.querySelectorAll('[data-slot="meter-segment"]')).toHaveLength(3);
		await expect(meter.querySelectorAll('[data-slot="meter-segment"][data-filled]')).toHaveLength(
			2,
		);
		await expect(meter.querySelector('[data-slot="meter-indicator"]')).toBeNull();
		await expectNoPageOverflow();
	},
});

/** The reading and its fill stay visible in the dark theme. */
export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** The success segments keep the same reading in the dark theme. */
export const SegmentedDark = meta.story({
	...Segmented.input,
	globals: { theme: "dark" },
});

/** The track stays bounded even when the supplied range is invalid or very large. */
export const SegmentRanges = meta.story({
	parameters: { controls: { include: ["size"] } },
	render: ({ size }) => (
		<div className="flex flex-col gap-3">
			{[
				{ label: "Unknown limit", max: Infinity, value: 25 },
				{ label: "Large limit", max: 1_000_000, value: 500_000 },
				{ label: "Fractional limit", max: 2.5, value: 1.25 },
				{ label: "Reversed limits", min: 5, max: 2, value: 3 },
			].map(({ label, ...range }) => (
				<Meter key={label} {...range} size={size}>
					<MeterLabel>{label}</MeterLabel>
					<MeterValue />
					<MeterTrack>
						<MeterSegments />
					</MeterTrack>
				</Meter>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		for (const [name, max, count, filled] of [
			["Unknown limit", "100", 20, 5],
			["Large limit", "1000000", 20, 10],
			["Fractional limit", "2.5", 3, 2],
			["Reversed limits", "5", 0, 0],
		] as const) {
			const meter = canvas.getByRole("meter", { name });
			await expect(meter).toHaveAttribute("aria-valuemax", max);
			await expect(meter.querySelectorAll('[data-slot="meter-segment"]')).toHaveLength(count);
			await expect(meter.querySelectorAll('[data-slot="meter-segment"][data-filled]')).toHaveLength(
				filled,
			);
		}
		await expectNoPageOverflow();
	},
});

/** The small meter stacks the reading above a track. The first segment starts at the minimum. */
export const Small = meta.story({
	argTypes: { value: { control: { type: "range", min: 1, max: 5, step: 1 } } },
	args: { size: "sm", min: 1, max: 5, value: 3, format: { style: "decimal" } },
	render: (args) => (
		<Meter {...args}>
			<MeterLabel>Confidence</MeterLabel>
			<MeterValue />
			<MeterTrack>
				<MeterSegments />
			</MeterTrack>
		</Meter>
	),
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("meter", { name: "Confidence" });
		await expect(meter).toHaveAttribute("aria-valuenow", "3");
		await expect(meter.querySelectorAll('[data-slot="meter-segment"]')).toHaveLength(4);
		await expect(meter.querySelectorAll('[data-slot="meter-segment"][data-filled]')).toHaveLength(
			2,
		);
		const track = meter.querySelector('[data-slot="meter-track"]');
		if (!track) {
			throw new Error("Missing meter track");
		}
		await expect(track.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			canvas.getByText("3").getBoundingClientRect().bottom,
		);
	},
});
