import { FileTextIcon } from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Item, ItemContent, ItemMedia, ItemTitle } from "@/components/ui/item";
import { paintedLayers } from "@/stories/focus";
import { expectControlOnScreen, expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Item,
	tags: ["autodocs"],
	globals: { viewport: { value: "reflow" } },
	args: { variant: "interactive", size: "sm" },
});

async function expectKeyboardFocus(item: HTMLElement) {
	await expect(item).toHaveFocus();
	await expect(item.matches(":focus-visible")).toBe(true);
	await expect(paintedLayers(getComputedStyle(item).boxShadow).length).toBeGreaterThan(0);
}

export const Link = meta.story({
	args: { onClick: fn(), dir: "rtl", lang: "ar" },
	render: ({ onClick, ...args }) => (
		<Item
			{...args}
			render={<a href="#review-details" />}
			onClick={(event) => {
				event.preventDefault();
				onClick?.(event);
			}}
		>
			<ItemMedia variant="icon">
				<FileTextIcon aria-hidden />
			</ItemMedia>
			<ItemContent>
				<ItemTitle>عرض تفاصيل المراجعة</ItemTitle>
			</ItemContent>
		</Item>
	),
	play: async ({ args, canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "عرض تفاصيل المراجعة" });
		const title = within(link).getByText("عرض تفاصيل المراجعة");
		const media = link.querySelector('[data-slot="item-media"]');
		await expect(link).toHaveAttribute("href", "#review-details");
		await expect(link).toHaveAttribute("data-variant", "interactive");
		await expect(link).toHaveAttribute("data-size", "sm");
		await expect(media?.getBoundingClientRect().left).toBeGreaterThan(
			title.getBoundingClientRect().right,
		);
		await userEvent.tab();
		await expectKeyboardFocus(link);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledTimes(1);
		await expectControlOnScreen(link);
		await expectNoPageOverflow();
	},
});

export const Button = meta.story({
	args: { onClick: fn(), children: "Mark as read" },
	render: (args) => <Item {...args} render={<button type="button" />} />,
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Mark as read" });
		await expect(button).toHaveAttribute("data-variant", "interactive");
		await userEvent.tab();
		await expectKeyboardFocus(button);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledTimes(1);
		await userEvent.keyboard(" ");
		await expect(args.onClick).toHaveBeenCalledTimes(2);
		await expect(button).toHaveFocus();
		await expectControlOnScreen(button);
		await expectNoPageOverflow();
	},
});
