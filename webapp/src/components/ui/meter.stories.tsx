import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Meter, MeterIndicator, MeterLabel, MeterTrack, MeterValue } from "@/components/ui/meter";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Meter,
	subcomponents: { MeterLabel, MeterValue, MeterTrack, MeterIndicator },
	tags: ["autodocs"],
	globals: { viewport: { value: "reflow" } },
	args: { value: 40, locale: "en-US" },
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
	args: {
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
			<MeterTrack className="h-2 gap-1 bg-transparent">
				{Array.from({ length: args.max ?? 3 }, (_, index) => (
					<span
						key={index + 1}
						className={
							index < args.value
								? "h-full flex-1 rounded-full bg-success"
								: "h-full flex-1 rounded-full bg-muted"
						}
					/>
				))}
			</MeterTrack>
		</Meter>
	),
	play: async ({ canvas }) => {
		const meter = canvas.getByRole("meter", { name: "Reviews without a finding" });
		await expect(meter).toHaveAttribute("aria-valuenow", "2");
		await expect(meter).toHaveAttribute("aria-valuetext", "2 of 3 reviews");
		await expect(meter.querySelectorAll('[data-slot="meter-track"]')).toHaveLength(1);
		await expect(meter.querySelectorAll('[data-slot="meter-track"] > span')).toHaveLength(3);
		await expect(meter.querySelector('[data-slot="meter-indicator"]')).toBeNull();
		await expectNoPageOverflow();
	},
});

/** The reading and its fill stay visible in the dark theme. */
export const DarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });
