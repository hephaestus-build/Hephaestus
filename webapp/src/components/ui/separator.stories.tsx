import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Separator } from "@/components/ui/separator";
import { expectNoPageOverflow } from "@/stories/reflow";

/** Use a decorative line when the surrounding content already conveys the division. */
const meta = preview.meta({
	component: Separator,
	tags: ["autodocs"],
	globals: { viewport: { value: "reflow" } },
});

export const Horizontal = meta.story({
	args: { "aria-label": "Archived reviews" },
	render: (args) => (
		<div className="grid gap-3">
			<p>Reviews to read</p>
			<Separator {...args} />
			<p>Reviews you archived</p>
		</div>
	),
	play: async ({ canvas }) => {
		const separator = canvas.getByRole("separator", { name: "Archived reviews" });
		await expect(separator).toHaveAttribute("aria-orientation", "horizontal");
		await expect(separator).toHaveAttribute("data-orientation", "horizontal");
		await expectNoPageOverflow();
	},
});

export const Vertical = meta.story({
	args: { orientation: "vertical", "aria-label": "حالة المراجعات" },
	render: (args) => (
		<div className="flex items-center gap-3" dir="rtl" lang="ar">
			<span>مراجعات جديدة</span>
			<Separator {...args} />
			<span>مراجعات مقروءة</span>
		</div>
	),
	play: async ({ canvas }) => {
		const separator = canvas.getByRole("separator", { name: "حالة المراجعات" });
		await expect(separator).toHaveAttribute("aria-orientation", "vertical");
		await expect(separator).toHaveAttribute("data-orientation", "vertical");
		const line = separator.getBoundingClientRect();
		await expect(line.height).toBeGreaterThan(line.width);
		await expect(canvas.getByText("مراجعات جديدة").getBoundingClientRect().left).toBeGreaterThan(
			line.right,
		);
		await expect(canvas.getByText("مراجعات مقروءة").getBoundingClientRect().right).toBeLessThan(
			line.left,
		);
		await expectNoPageOverflow();
	},
});

export const Decorative = meta.story({
	args: { decorative: true },
	render: (args) => (
		<div className="grid gap-3">
			<p>Sign in with a passkey</p>
			<Separator {...args} />
			<p>Or sign in with email</p>
		</div>
	),
	play: async ({ canvas }) => {
		const line = canvas.getByRole("none");
		await expect(canvas.queryByRole("separator")).toBeNull();
		await expect(line).toHaveAttribute("data-orientation", "horizontal");
		await expect(line).not.toHaveAttribute("aria-orientation");
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...Horizontal.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
