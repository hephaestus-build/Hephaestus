import {
	ArrowUpRightIcon,
	CircleAlertIcon,
	CircleCheckIcon,
	CircleXIcon,
	GitBranchIcon,
	TriangleAlertIcon,
} from "lucide-react";
import type { ComponentProps } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";
import { expectNoPageOverflow } from "@/stories/reflow";

const passed = ["success", "Passed", CircleCheckIcon] as const;
const checks = [
	["destructive", "Failed", CircleXIcon],
	passed,
	["warning", "Needs attention", TriangleAlertIcon],
] as const;

const examples = [
	["default", "Required"],
	["secondary", "Optional"],
	...checks,
	["outline", "Draft"],
	["muted", "Archived"],
	["highlight", "Hephaestus"],
	["label", "Documentation"],
	["ghost", "Internal"],
	["link", "Review checks", ArrowUpRightIcon],
] as const satisfies readonly (readonly [
	NonNullable<ComponentProps<typeof Badge>["variant"]>,
	string,
	typeof CircleCheckIcon?,
])[];

const meta = preview.meta({
	component: Badge,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	args: { size: "default", variant: "success" },
	argTypes: {
		variant: { control: "inline-radio", options: checks.map(([variant]) => variant) },
		size: { control: "inline-radio", options: ["xs", "default", "lg"] },
	},
	render: (args) => {
		const [, label, Icon] = checks.find(([variant]) => variant === args.variant) ?? passed;
		return (
			<section aria-labelledby="review-check" className="mx-auto max-w-sm space-y-3 text-sm">
				<h2 id="review-check" className="font-semibold">
					Review check
				</h2>
				<div className="flex items-center justify-between gap-3">
					<div className="space-y-0.5">
						<p className="font-medium">Unit tests</p>
						<p className="flex items-center gap-1 text-xs text-muted-foreground">
							<GitBranchIcon aria-hidden className="size-3" />
							fix/invite-link
						</p>
					</div>
					<Badge {...args}>
						<Icon aria-hidden />
						{label}
					</Badge>
				</div>
			</section>
		);
	},
});

export const StatusInContext = meta.story({
	play: async ({ canvas }) => {
		const check = canvas.getByRole("region", { name: "Review check" });
		await expect(check).toHaveTextContent("Unit tests");
		await expect(canvas.getByText("Passed")).toHaveAttribute("data-variant", "success");
		await expectNoPageOverflow();
	},
});

export const Variants = meta.story({
	parameters: { controls: { include: ["size"] } },
	render: (args, { id }) => (
		<div className="mx-auto max-w-sm">
			<ul aria-label="Review labels" className="grid gap-1.5 text-sm">
				{examples.map(([variant, label, Icon]) => (
					<li
						key={variant}
						id={variant === "success" ? `${id}-checks` : undefined}
						className="grid grid-cols-[7rem_1fr] items-center gap-2 py-0.5 [--label-foreground:var(--group-blue-foreground)] [--label:var(--group-blue)]"
					>
						<code className="text-xs text-muted-foreground">{variant}</code>
						<Badge
							{...args}
							variant={variant}
							render={variant === "link" ? <a href={`#${id}-checks`} /> : undefined}
						>
							{Icon && <Icon aria-hidden />}
							{label}
						</Badge>
					</li>
				))}
			</ul>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Review labels" });
		for (const [variant, label] of examples) {
			const badge = canvas.getByText(label, { selector: "[data-slot=badge]" });
			await expect(list).toContainElement(badge);
			await expect(badge).toHaveAttribute("data-variant", variant);
			await expect(badge).toBeVisible();
		}
		const link = canvas.getByRole("link", { name: "Review checks" });
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await userEvent.tab();
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...Variants.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});

/** A highlighted row adds its own color beneath the translucent badge. */
export const SelectedRow = meta.story({
	parameters: { controls: { include: ["size"] } },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	render: ({ size }) => (
		<div className="flex flex-wrap items-center gap-2 rounded-lg bg-muted p-3">
			<Badge size={size} variant="destructive">
				<CircleAlertIcon aria-hidden />
				Failed
			</Badge>
			<Badge size={size} variant="success">
				<CircleCheckIcon aria-hidden />
				Passed
			</Badge>
			<Badge size={size} variant="warning">
				<TriangleAlertIcon aria-hidden />
				Warning
			</Badge>
		</div>
	),
});
