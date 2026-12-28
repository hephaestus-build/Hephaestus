import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { DotSeparator, Separator } from "@/components/ui/separator";
import { expectNoPageOverflow } from "@/stories/reflow";

/** Use a decorative line when the surrounding content already conveys the division. */
const meta = preview.type<{ args: { muted?: boolean } }>().meta({
	component: Separator,
	subcomponents: { DotSeparator },
	globals: { viewport: { value: "reflow" } },
});

export const Horizontal = meta.story({
	parameters: { controls: { include: ["orientation", "decorative"] } },
	args: { orientation: "horizontal", decorative: false },
	argTypes: {
		orientation: { control: "inline-radio", options: ["horizontal", "vertical"] },
		decorative: { control: "boolean" },
	},
	render: (args) => (
		<div className={args.orientation === "vertical" ? "flex items-center gap-3" : "grid gap-3"}>
			<p>Reviews to read</p>
			<Separator {...args} aria-label={args.decorative === true ? undefined : "Archived reviews"} />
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

/** Inline facts use the line height of the text. A flex row supplies its own gap. */
export const BetweenFacts = meta.story({
	args: { muted: false },
	parameters: { controls: { include: ["muted"] } },
	argTypes: { muted: { control: "boolean", description: "Use a quieter dot between facts." } },
	render: ({ muted }) => (
		<div className="grid gap-3 text-sm">
			<p>
				Pull request #42
				<DotSeparator inline muted={muted} />
				Updated yesterday
			</p>
			<div className="flex items-center gap-2">
				<span>3 reviews</span>
				<DotSeparator muted={muted} />
				<span>2 comments</span>
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		// The dot is quiet for assistive technology, and copied text still reads as before.
		await expect(canvas.getByText(/^Pull request/u)).toHaveTextContent(
			"Pull request #42 · Updated yesterday",
		);
		await expect(canvas.getByText("2 comments").previousElementSibling).toHaveAttribute(
			"aria-hidden",
			"true",
		);
	},
});

export const DarkMode = meta.story({
	...Horizontal.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
