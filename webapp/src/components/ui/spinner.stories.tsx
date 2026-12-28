import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Spinner } from "@/components/ui/spinner";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Spinner,
	args: { className: "size-4" },
	argTypes: {
		className: {
			options: ["size-3", "size-4"],
			control: {
				type: "inline-radio",
				labels: { "size-3": "Compact (0.75rem)", "size-4": "Default (1rem)" },
			},
		},
	},
	parameters: { controls: { include: ["className"] } },
	globals: { viewport: { value: "reflow" } },
});

export const Decorative = meta.story({
	render: (args) => (
		<div className="flex items-center gap-2">
			<Spinner {...args} />
			<span>Checking for new feedback…</span>
		</div>
	),
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement.querySelector("svg")).toHaveAttribute("aria-hidden", "true");
		await expect(canvas.queryByRole("status")).toBeNull();
		await expectNoPageOverflow();
	},
});

export const NamedStatus = meta.story({
	args: { role: "status", "aria-label": "Checking for new feedback" },
	render: (args) => (
		<div className="flex items-center gap-2">
			<Spinner {...args} />
			<span aria-hidden="true">Checking for new feedback…</span>
		</div>
	),
	play: async ({ canvas }) => {
		const status = canvas.getByRole("status", { name: "Checking for new feedback" });
		const reducesMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
		await expect(status).toBeVisible();
		await expect(getComputedStyle(status).animationName).toBe(reducesMotion ? "none" : "spin");
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...Decorative.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
