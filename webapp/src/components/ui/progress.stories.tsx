import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Progress,
	ProgressIndicator,
	ProgressLabel,
	ProgressTrack,
	ProgressValue,
} from "@/components/ui/progress";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Progress,
	subcomponents: { ProgressIndicator, ProgressLabel, ProgressTrack, ProgressValue },
	globals: { viewport: { value: "reflow" } },
});

/** The fill starts at the right edge. Move the value to its maximum to see the completed state. */
export const Determinate = meta.story({
	parameters: { controls: { include: ["value"] } },
	argTypes: { value: { control: { type: "range", min: 1, max: 5, step: 1 } } },
	args: { min: 1, max: 5, value: 3, dir: "rtl", lang: "ar" },
	render: (args) => (
		<Progress {...args}>
			<ProgressLabel>مراجعة التغييرات</ProgressLabel>
			<ProgressValue />
			<ProgressTrack>
				<ProgressIndicator />
			</ProgressTrack>
		</Progress>
	),
	play: async ({ canvas }) => {
		const bar = canvas.getByRole("progressbar", { name: "مراجعة التغييرات" });
		await expect(bar).toHaveAttribute("aria-valuenow", "3");
		await expect(bar).toHaveAttribute("aria-valuemin", "1");
		await expect(bar).toHaveAttribute("aria-valuemax", "5");
		await expect(bar).toHaveAttribute("data-progressing");
		const track = bar.querySelector('[data-slot="progress-track"]');
		const indicator = track?.querySelector<HTMLElement>('[data-slot="progress-indicator"]');
		await expect(indicator?.style.width).toBe("50%");
		await expect(indicator?.getBoundingClientRect().right).toBe(
			track?.getBoundingClientRect().right,
		);
		await expectNoPageOverflow();
	},
});

export const Indeterminate = meta.story({
	parameters: { controls: { include: ["aria-label"] } },
	args: { value: null, "aria-label": "Preparing the review" },
	play: async ({ canvas }) => {
		const bar = canvas.getByRole("progressbar", { name: "Preparing the review" });
		await expect(bar).toHaveAttribute("data-indeterminate");
		await expect(bar).not.toHaveAttribute("aria-valuenow");
		await expect(bar).not.toHaveAttribute("aria-valuetext");
		const indicator = bar.querySelector('[data-slot="progress-indicator"]');
		await expect(indicator).toHaveAttribute("data-indeterminate");
		await expect(indicator?.getBoundingClientRect().width).toBeGreaterThan(0);
		const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
		await expect(getComputedStyle(indicator ?? document.body).animationName).toBe(
			reduced ? "none" : "pulse",
		);
		await expectNoPageOverflow();
	},
});

export const Complete = meta.story({
	parameters: { controls: { include: ["aria-label"] } },
	args: { value: 100, "aria-label": "Review export" },
	play: async ({ canvas }) => {
		const bar = canvas.getByRole("progressbar", { name: "Review export" });
		await expect(bar).toHaveAttribute("aria-valuenow", "100");
		await expect(bar).toHaveAttribute("data-complete");
		const indicator = bar.querySelector<HTMLElement>('[data-slot="progress-indicator"]');
		await expect(indicator?.style.width).toBe("100%");
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...Determinate.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
