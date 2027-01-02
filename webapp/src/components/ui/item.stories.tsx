import { BellIcon, ChevronRightIcon, FileTextIcon, MailIcon } from "lucide-react";
import { useState, type ComponentProps } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { primitiveDocs } from "@/stories/story-groups";

import { Button as Action } from "@/components/ui/button";
import {
	ItemActions,
	ItemDescription,
	ItemFooter,
	ItemGroup,
	ItemHeader,
	ItemSeparator,
	Item,
	ItemContent,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Switch } from "@/components/ui/switch";
import { expectFocusRing } from "@/stories/focus";
import { expectControlOnScreen, expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Item,
	subcomponents: {
		ItemActions,
		ItemContent,
		ItemDescription,
		ItemFooter,
		ItemGroup,
		ItemHeader,
		ItemMedia,
		ItemSeparator,
		ItemTitle,
	},
	parameters: { layout: "padded", controls: { include: ["size"] } },
	argTypes: { size: { control: "inline-radio", options: ["xs", "sm", "default"] } },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-lg">
				<Story />
			</div>
		),
	],
});

/** Each setting has its own switch. Tab moves directly between switches. */
export const Settings = meta.story({
	parameters: { controls: { include: ["size", "variant"] } },
	argTypes: {
		variant: { control: "inline-radio", options: ["default", "row", "muted", "outline"] },
	},
	args: { size: "default", variant: "row" },
	render: (args) => (
		<ItemGroup aria-label="Notifications">
			<Item {...args} role="listitem">
				<ItemMedia variant="icon">
					<MailIcon aria-hidden />
				</ItemMedia>
				<ItemContent>
					<ItemTitle>Weekly summary</ItemTitle>
					<ItemDescription>Get an email every Monday.</ItemDescription>
				</ItemContent>
				<ItemActions>
					<Switch aria-label="Weekly summary" defaultChecked />
				</ItemActions>
			</Item>
			<Item {...args} role="listitem">
				<ItemMedia variant="icon">
					<BellIcon aria-hidden />
				</ItemMedia>
				<ItemContent>
					<ItemTitle>Review requests</ItemTitle>
					<ItemDescription>Notify me when someone asks for a review.</ItemDescription>
				</ItemContent>
				<ItemActions>
					<Switch aria-label="Review requests" />
				</ItemActions>
			</Item>
		</ItemGroup>
	),
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Notifications" });
		const rows = within(list).getAllByRole("listitem");
		await expect(rows).toHaveLength(2);
		const [first, second] = rows;
		if (!first || !second) {
			throw new Error("Expected both notification settings.");
		}
		await expect(second.getBoundingClientRect().top).toBeCloseTo(
			first.getBoundingClientRect().bottom,
		);
		const summary = within(list).getByRole("switch", { name: "Weekly summary" });
		const requests = within(list).getByRole("switch", { name: "Review requests" });
		await userEvent.tab();
		await expect(summary).toHaveFocus();
		await userEvent.tab();
		await expect(requests).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(requests).toBeChecked();
		await expect(summary).toBeChecked();
		await userEvent.keyboard(" ");
		await expect(requests).not.toBeChecked();
		await expectNoPageOverflow();
	},
});

/**
 * A description that is a sentence keeps its measure on a phone: the worded action moves below it.
 * A name with a short note keeps its action beside it.
 */
export const SentenceMeasure = meta.story({
	args: { variant: "row" },
	render: (args) => (
		<ItemGroup render={<ul />} variant="outline" className="max-w-80">
			<Item {...args} render={<li />}>
				<ItemContent measure="sentence">
					<ItemTitle>Weekly summary</ItemTitle>
					<ItemDescription>
						Every member gets one message each Monday about the work that changed.
					</ItemDescription>
				</ItemContent>
				<ItemActions>
					<Action size="sm" variant="outline">
						Open settings
					</Action>
				</ItemActions>
			</Item>
			<Item {...args} render={<li />}>
				<ItemContent>
					<ItemTitle>Alex Example</ItemTitle>
					<ItemDescription>Admin</ItemDescription>
				</ItemContent>
				<ItemActions>
					<Action size="sm" variant="outline">
						Open profile
					</Action>
				</ItemActions>
			</Item>
		</ItemGroup>
	),
	play: async ({ canvas }) => {
		const sentence = canvas.getByText(/Every member gets one message/u);
		await expect(
			canvas.getByRole("button", { name: "Open settings" }).getBoundingClientRect().top,
		).toBeGreaterThanOrEqual(sentence.getBoundingClientRect().bottom);
		await expect(
			canvas.getByRole("button", { name: "Open profile" }).getBoundingClientRect().top,
		).toBeLessThan(canvas.getByText("Admin").getBoundingClientRect().bottom);
		await expectNoPageOverflow();
	},
});

function InvitationRow(props: ComponentProps<typeof Item>) {
	const [sent, setSent] = useState(false);
	return (
		<div className="max-w-64">
			<Item {...props}>
				<ItemContent>
					<ItemTitle role="status">{sent ? "Invitation sent" : "Invitation expired"}</ItemTitle>
					<ItemDescription>
						{sent
							? "Alex has seven days to join the workspace."
							: "The link for alex@engineering.example.com expired yesterday. Send a new link to invite Alex to the workspace."}
					</ItemDescription>
				</ItemContent>
				<ItemActions>
					<Action size="sm" variant="outline" onClick={() => setSent(!sent)}>
						{sent ? "Revoke invitation" : "Send a new invitation"}
					</Action>
				</ItemActions>
			</Item>
		</div>
	);
}

/** A long action moves below the full explanation in a narrow panel. */
export const Invitation = meta.story({
	args: { variant: "outline", size: "sm" },
	render: (args) => <InvitationRow {...args} />,
	play: async ({ canvas, userEvent }) => {
		const description = canvas.getByText(/The link for/u);
		const action = canvas.getByRole("button", { name: "Send a new invitation" });
		await expect(description.scrollHeight).toBeLessThanOrEqual(description.clientHeight + 1);
		await expect(action.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			description.getBoundingClientRect().bottom,
		);
		await userEvent.tab();
		await expect(action).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("status")).toHaveTextContent("Invitation sent");
		await expect(action).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(canvas.getByRole("status")).toHaveTextContent("Invitation expired");
		await expectNoPageOverflow();
	},
});

/** One destination makes the entire record a link. */
export const Linked = meta.story({
	args: { variant: "muted", size: "sm" },
	render: (args) => (
		<Item {...args} render={<a href={primitiveDocs("description-list")} target="_top" />}>
			<ItemMedia variant="icon">
				<FileTextIcon aria-hidden />
			</ItemMedia>
			<ItemContent>
				<ItemTitle>Description List</ItemTitle>
				<ItemDescription>See how to show the details of one record.</ItemDescription>
			</ItemContent>
			<ChevronRightIcon aria-hidden className="size-4 text-muted-foreground rtl:rotate-180" />
		</Item>
	),
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: /Description List/u });
		await expect(link).toHaveAttribute("href", primitiveDocs("description-list"));
		await userEvent.tab();
		await expectFocusRing(link);
	},
});

export const Link = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { variant: "interactive", size: "sm", onClick: fn(), dir: "rtl", lang: "ar" },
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
		await expectFocusRing(link);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledTimes(1);
		await expectControlOnScreen(link);
		await expectNoPageOverflow();
	},
});

export const Button = meta.story({
	args: { variant: "interactive", size: "xs", onClick: fn(), children: "Mark as read" },
	render: (args) => <Item {...args} render={<button type="button" />} />,
	play: async ({ args, canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Mark as read" });
		await expect(button).toHaveAttribute("data-variant", "interactive");
		await userEvent.tab();
		await expectFocusRing(button);
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledTimes(1);
		await userEvent.keyboard(" ");
		await expect(args.onClick).toHaveBeenCalledTimes(2);
		await expect(button).toHaveFocus();
		await expectControlOnScreen(button);
		await expectNoPageOverflow();
	},
});

export const DarkMode = meta.story({
	...Settings.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});

/** The frame preserves list semantics and leaves room for focus on the first and last row. */
export const FramedList = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: ({ size }) => (
		<ItemGroup variant="outline" render={<ul />} aria-label="Guides">
			{["Table", "Pagination"].map((title) => (
				<li key={title}>
					<Item
						variant="row"
						size={size}
						render={
							<a href={primitiveDocs(title === "Table" ? "table" : "pagination")} target="_top" />
						}
					>
						<ItemContent>
							<ItemTitle>{title}</ItemTitle>
						</ItemContent>
						<ChevronRightIcon aria-hidden className="size-4 rtl:rotate-180" />
					</Item>
				</li>
			))}
		</ItemGroup>
	),
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Guides" });
		await expect(list.tagName).toBe("UL");
		await expect(within(list).getAllByRole("listitem")).toHaveLength(2);
		for (const link of within(list).getAllByRole("link")) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
			await expectControlOnScreen(link);
			await expectFocusRing(link);
		}
		await expectNoPageOverflow();
	},
});
