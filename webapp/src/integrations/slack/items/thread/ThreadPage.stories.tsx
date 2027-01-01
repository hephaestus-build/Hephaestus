import { Suspense, useState } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { InlineLink } from "@/components/ui/inline-link";
import { EarlierMessages, type EarlierMessagesProps } from "@/integrations/items/EarlierMessages";
import { itemPageParts } from "@/stories/integrations/item-page-parts";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ownThread } from "./own-thread";
import { ThreadPage } from "./ThreadPage";
import { earlierReplies, longThread, threadPage } from "./work-fixtures";

const { reference } = threadPage.work.item;
const open = (
	<InlineLink href={reference.url} external tone="action" size="sm">
		Open in Slack
	</InlineLink>
);

const meta = preview.meta({
	component: ThreadPage,
	parameters: { layout: "padded" },
	args: {
		...itemPageParts,
		reference,
		level: 2,
		density: "page",
		asOf: threadPage.work.asOf,
		open,
		itemId: threadPage.work.item.id,
		thread: threadPage.thread,
		channel: { name: "#route-planning", visibility: "public" },
	},
});

/** The page as the item route builds it: from the tool's own read. */
export const Default = meta.story({
	tags: ["page"],
	render: (args) => <Suspense>{ownThread(threadPage).detail(2).renderItem?.(args)}</Suspense>,
	play: async ({ canvas }) => {
		const title = await canvas.findByRole("heading", { level: 1 });
		await expect(title).toHaveTextContent(
			"Should the route keep a stop that closed for the winter?",
		);
		await expect(canvas.queryByText(/As of/u)).toBeNull();
		await expect(canvas.getAllByRole("heading", { level: 1 })).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: /route-planning/u })).toHaveAttribute(
			"href",
			"https://trailhead.slack.com/archives/C07ROUTES",
		);
		await expect(canvas.getByRole("link", { name: /Open in Slack/u })).toBeVisible();
		// Slack counts the replies under the first message.
		const first = canvas.getByText(/Riders who saved Larch Pass/u);
		const count = canvas.getByText("4 replies");
		await expect(first).toAppearBefore(count);
		await expect(count).toAppearBefore(
			canvas.getByText(/I would keep the stop and mark it closed/u),
		);
		const side = within(canvas.getByRole("complementary", { name: "Thread details" }));
		await expect(side.getByText("Priya Nair")).toBeVisible();
	},
});

export const WideDrawer = meta.story({
	args: { level: 3, density: "level" },
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas }) => {
		const side = await canvas.findByRole("complementary");
		const content = side.previousElementSibling;
		await expect(side.getBoundingClientRect().left).toBeGreaterThan(
			content?.getBoundingClientRect().right ?? Infinity,
		);
	},
});

export const Drawer = meta.story({
	args: { level: 3, density: "level" },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: /Should the route keep/u }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
		await expectNoPageOverflow();
	},
});

/** Part of a thread claims no reply count, in the messages or beside them. */
export const PartOfThread = meta.story({
	args: {
		thread: {
			...threadPage.thread,
			incomplete: true,
			messages: threadPage.thread.messages.slice(2),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Thread" })).toBeVisible();
		await expect(canvas.queryByText(/Should the route keep/u)).toBeNull();
		await expect(canvas.getByText("Partial thread · 3 messages shown")).toBeVisible();
		await expect(canvas.queryByText(/\d replies/u)).toBeNull();
	},
});

export const EditedOpening = meta.story({
	args: { reference: { ...reference, title: "Previous opening" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(
			"Should the route keep a stop that closed for the winter?",
		);
		await expect(canvas.queryByText("Previous opening")).toBeNull();
	},
});

function LoadedOnPress({ children }: EarlierMessagesProps) {
	const [loaded, setLoaded] = useState(false);
	return children({
		replies: loaded ? earlierReplies : [],
		hasMore: !loaded,
		isLoadingMore: false,
		onLoadMore: () => setLoaded(true),
	});
}

/** The older replies of a long thread load between its first message and its newest ones. */
export const LongThread = meta.story({
	args: { thread: longThread },
	render: (args) => (
		<WorkWorkspace value="trailhead">
			<EarlierMessages value={LoadedOnPress}>
				<ThreadPage {...args} />
			</EarlierMessages>
		</WorkWorkspace>
	),
	play: async ({ canvas, userEvent }) => {
		const side = within(canvas.getByRole("complementary", { name: "Thread details" }));
		await expect(side.queryByText("Replies")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show earlier replies" }));
		const older = await canvas.findByText(/Three riders wrote to us/u);
		await expect(canvas.getByText(/Riders who saved Larch Pass/u)).toAppearBefore(older);
		await expect(older).toAppearBefore(canvas.getByText(/Can the directions skip/u));
		// Now every message is here, so the page can count them.
		await expect(canvas.getByText("4 replies")).toBeVisible();
		await expect(side.getByText("Replies")).toBeVisible();
	},
});

/** One message alone, for a link to that part. An unknown address gives nothing. */
export const OneMessage = meta.story({
	render: (args) => {
		const { renderPart } = ownThread(threadPage).detail(2);
		return (
			<Suspense>
				{renderPart?.(`message:${threadPage.thread.messages[2]?.id ?? ""}`, args)}
				{renderPart?.("message:0", args) ?? <p>No such message</p>}
			</Suspense>
		);
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/I drew the closed state/u)).toBeVisible();
		await expect(canvas.getByText("Priya Nair")).toBeVisible();
		await expect(canvas.queryByText(/Riders who saved Larch Pass/u)).toBeNull();
		await expect(canvas.getByText("No such message")).toBeVisible();
	},
});

/** The linked message is further back than the page of the thread, so it loads by itself. */
export const OneEarlierMessage = meta.story({
	render: (args) => (
		<WorkWorkspace value="trailhead">
			<EarlierMessages value={LoadedOnPress}>
				<Suspense>
					{ownThread({ ...threadPage, thread: longThread })
						.detail(2)
						.renderPart?.(`message:${earlierReplies[0]?.id ?? ""}`, args)}
				</Suspense>
			</EarlierMessages>
		</WorkWorkspace>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/Three riders wrote to us/u)).toBeVisible();
		await expect(canvas.queryByText(/Riders who saved Larch Pass/u)).toBeNull();
	},
});
