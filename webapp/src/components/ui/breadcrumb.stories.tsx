import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Breadcrumb,
	BreadcrumbEllipsis,
	BreadcrumbItem,
	BreadcrumbLink,
	BreadcrumbList,
	BreadcrumbPage,
	BreadcrumbSeparator,
} from "@/components/ui/breadcrumb";
import { Button } from "@/components/ui/button";
import { expectNoPageOverflow } from "@/stories/reflow";

/** [APG breadcrumb pattern](https://www.w3.org/WAI/ARIA/apg/patterns/breadcrumb/). */
const meta = preview.meta({
	component: Breadcrumb,
	subcomponents: {
		BreadcrumbItem,
		BreadcrumbList,
		BreadcrumbLink,
		BreadcrumbPage,
		BreadcrumbSeparator,
		BreadcrumbEllipsis,
	},
	parameters: { layout: "centered" },
	argTypes: { dir: { control: "inline-radio", options: ["ltr", "rtl"] } },
	args: { dir: "ltr" },
	render: (args) => (
		<div className="grid gap-3">
			<Breadcrumb {...args}>
				<BreadcrumbList compact>
					<BreadcrumbItem>
						<BreadcrumbLink href="?view=workspace">Workspace</BreadcrumbLink>
					</BreadcrumbItem>
					<BreadcrumbSeparator />
					<BreadcrumbItem>
						<BreadcrumbEllipsis />
					</BreadcrumbItem>
					<BreadcrumbSeparator />
					<BreadcrumbItem>
						<BreadcrumbLink render={<a href="?view=reviews" />}>Reviews</BreadcrumbLink>
					</BreadcrumbItem>
					<BreadcrumbSeparator />
					<BreadcrumbItem>
						<BreadcrumbPage>Review details</BreadcrumbPage>
					</BreadcrumbItem>
				</BreadcrumbList>
			</Breadcrumb>
			<Button variant="outline">Continue</Button>
		</div>
	),
});

/** Tab visits each ancestor and skips the current page. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trail = within(canvas.getByRole("navigation", { name: "breadcrumb" }));
		const workspace = trail.getByRole("link", { name: "Workspace" });
		const reviews = trail.getByRole("link", { name: "Reviews" });
		const current = trail.getByText("Review details");
		await expect(workspace).toHaveAttribute("href", "?view=workspace");
		await expect(reviews).toHaveAttribute("href", "?view=reviews");
		await expect(current).toHaveAttribute("aria-current", "page");
		await expect(trail.getAllByRole("link")).toHaveLength(2);
		await userEvent.tab();
		await expect(workspace).toHaveFocus();
		await userEvent.tab();
		await expect(reviews).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Continue" })).toHaveFocus();
	},
});

/** A long identifier wraps without moving the path outside the page. */
export const LongPath = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Breadcrumb {...args}>
			<BreadcrumbList>
				<BreadcrumbItem>
					<BreadcrumbLink href="?view=review">Review</BreadcrumbLink>
				</BreadcrumbItem>
				<BreadcrumbSeparator />
				<BreadcrumbItem>
					<BreadcrumbPage>
						workspace-invitation-and-membership-notification-delivery-service
					</BreadcrumbPage>
				</BreadcrumbItem>
			</BreadcrumbList>
		</Breadcrumb>
	),
	play: async () => expectNoPageOverflow(),
});

/** The separator follows the direction of the path. */
export const RightToLeft = meta.story({
	args: { dir: "rtl" },
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		const separator = canvas
			.getByRole("navigation")
			.querySelector("[data-slot=breadcrumb-separator] svg");
		if (!separator) {
			throw new Error("Missing breadcrumb separator");
		}
		await expect(getComputedStyle(separator).rotate).toBe("180deg");
	},
});
