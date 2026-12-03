import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { expectNoPageOverflow } from "@/stories/reflow";

/** Set the title's heading level to match its place in the page outline. */
const meta = preview.meta({
	component: Card,
	tags: ["autodocs"],
	globals: { viewport: { value: "reflow" } },
});

export const Summary = meta.story({
	render: (args) => {
		const titleId = "summary-title";
		return (
			<Card {...args} role="group" aria-labelledby={titleId}>
				<CardHeader>
					<CardTitle id={titleId} role="heading" aria-level={2}>
						Weekly practice summary
					</CardTitle>
					<CardDescription>Feedback on your recent work</CardDescription>
				</CardHeader>
				<CardContent>Three reviews are ready to read.</CardContent>
				<CardFooter>Updated weekly</CardFooter>
			</Card>
		);
	},
	play: async ({ canvas }) => {
		const card = canvas.getByRole("group", { name: "Weekly practice summary" });
		const heading = within(card).getByRole("heading", {
			name: "Weekly practice summary",
			level: 2,
		});
		await expect(heading.parentElement).toHaveAttribute("data-slot", "card-header");
		await expect(within(card).getByText("Feedback on your recent work")).toHaveAttribute(
			"data-slot",
			"card-description",
		);
		await expect(
			[...card.children].map((part) =>
				part instanceof HTMLElement ? part.dataset.slot : undefined,
			),
		).toEqual(["card-header", "card-content", "card-footer"]);
		await expectNoPageOverflow();
	},
});

export const CompactWithAction = meta.story({
	args: { size: "sm", variant: "muted", dir: "rtl", lang: "ar" },
	render: (args) => {
		const titleId = "review-title";
		return (
			<Card {...args} role="group" aria-labelledby={titleId}>
				<CardHeader band>
					<CardTitle id={titleId} role="heading" aria-level={3}>
						مراجعة التغييرات
					</CardTitle>
					<CardAction>
						<Button size="sm" variant="outline">
							عرض
						</Button>
					</CardAction>
				</CardHeader>
				<CardContent>ملاحظات حول آخر التغييرات.</CardContent>
			</Card>
		);
	},
	play: async ({ canvas, userEvent }) => {
		const card = canvas.getByRole("group", { name: "مراجعة التغييرات" });
		const heading = within(card).getByRole("heading", { name: "مراجعة التغييرات", level: 3 });
		const action = within(card).getByRole("button", { name: "عرض" });
		await expect(card).toHaveAttribute("data-size", "sm");
		await expect(card).toHaveAttribute("data-variant", "muted");
		await expect(heading.parentElement).toHaveAttribute("data-band");
		await expect(action.getBoundingClientRect().right).toBeLessThanOrEqual(
			heading.getBoundingClientRect().left,
		);
		await userEvent.tab();
		await expect(action).toHaveFocus();
		await expectNoPageOverflow();
	},
});
