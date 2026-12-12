import type { ComponentProps } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";
import { expectNoPageOverflow } from "@/stories/reflow";

const examples = [
	["default", "Required"],
	["secondary", "Optional"],
	["destructive", "Failed"],
	["success", "Passed"],
	["warning", "Needs attention"],
	["outline", "Draft"],
	["muted", "Archived"],
	["highlight", "Hephaestus"],
	["label", "Documentation"],
	["ghost", "Internal"],
	["link", "Review history"],
] as const satisfies readonly [NonNullable<ComponentProps<typeof Badge>["variant"]>, string][];

const meta = preview.meta({
	component: Badge,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	tags: ["autodocs"],
	args: { children: "Passed", variant: "success" },
	render: (args) => (
		<section aria-labelledby="review-check">
			<h2 id="review-check">Review check</h2>
			<p>
				Unit tests: <Badge {...args} />
			</p>
		</section>
	),
});

export const StatusInContext = meta.story({
	play: async ({ canvas }) => {
		const check = canvas.getByRole("region", { name: "Review check" });
		await expect(check).toHaveTextContent("Unit tests: Passed");
		await expect(canvas.getByText("Passed")).toHaveAttribute("data-variant", "success");
		await expectNoPageOverflow();
	},
});

export const Variants = meta.story({
	render: (args) => (
		<>
			<ul aria-label="Review labels" className="flex list-none flex-wrap gap-2">
				{examples.map(([variant, label]) => (
					<li
						key={variant}
						className={
							variant === "label"
								? "[--label-foreground:var(--color-secondary-foreground)] [--label:var(--color-secondary)]"
								: undefined
						}
					>
						<Badge
							{...args}
							variant={variant}
							render={variant === "link" ? <a href="#review-history" /> : undefined}
						>
							{label}
						</Badge>
					</li>
				))}
			</ul>
			<h2 id="review-history">Review history</h2>
		</>
	),
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Review labels" });
		for (const [variant, label] of examples) {
			const badge = canvas.getByText(label, { selector: "[data-slot=badge]" });
			await expect(list).toContainElement(badge);
			await expect(badge).toHaveAttribute("data-variant", variant);
			await expect(badge).toBeVisible();
		}
		const link = canvas.getByRole("link", { name: "Review history" });
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expectNoPageOverflow();
	},
});
