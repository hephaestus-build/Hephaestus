import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Spinner } from "@/components/ui/spinner";
import { expectNoPageOverflow } from "@/stories/reflow";

/**
 * Use a skeleton for a region with a known shape. Gate a standalone spinner for other work with
 * `usePendingSpinner`. For an activated control, use its `pending` prop.
 */
const meta = preview.meta({
	component: Spinner,
	tags: ["autodocs"],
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
