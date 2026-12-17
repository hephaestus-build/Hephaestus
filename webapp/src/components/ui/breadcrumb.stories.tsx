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

/** [APG breadcrumb pattern](https://www.w3.org/WAI/ARIA/apg/patterns/breadcrumb/). */
const meta = preview.meta({
	component: Breadcrumb,
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	render: (args) => (
		<div className="grid gap-3">
			<Breadcrumb {...args}>
				<BreadcrumbList>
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

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trail = within(canvas.getByRole("navigation", { name: "breadcrumb" }));
		const workspace = trail.getByRole("link", { name: "Workspace" });
		const reviews = trail.getByRole("link", { name: "Reviews" });
		const current = trail.getByRole("link", { name: "Review details", current: "page" });
		await expect(workspace).toHaveAttribute("href", "?view=workspace");
		await expect(reviews).toHaveAttribute("href", "?view=reviews");
		await expect(current).toHaveAttribute("aria-disabled", "true");
		await userEvent.tab();
		await expect(workspace).toHaveFocus();
		await userEvent.tab();
		await expect(reviews).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Continue" })).toHaveFocus();
	},
});
