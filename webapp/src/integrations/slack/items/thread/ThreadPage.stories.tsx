import { Suspense } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { adapter } from "@/integrations/slack/artwork";
import { itemPageParts } from "@/stories/integrations/item-page-parts";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ThreadMessages } from "./ThreadMessages";
import { ThreadPage } from "./ThreadPage";
import { threadPeople, threadWork } from "./work-example";

const { reference } = threadWork.item;
const open = (
	<InlineLink href={reference.url} external tone="action" size="sm">
		Open in Slack
	</InlineLink>
);
const page = {
	...itemPageParts,
	reference,
	level: 2,
	density: "page",
	asOf: threadWork.asOf,
	open,
	discussion: <ThreadMessages discussion={threadWork.discussion} actors={threadPeople} />,
} as const;

const meta = preview.meta({
	component: ThreadPage,
	parameters: { layout: "padded" },
	args: {
		...page,
		thread: threadWork.discussion,
		actors: threadPeople,
		channel: { name: "#route-planning", visibility: "public" },
	},
});

/** The page as the item route builds it: through the tool's own `workDetail`. */
export const Default = meta.story({
	tags: ["page"],
	render: (args) => <Suspense>{adapter.workDetail(threadWork)?.renderItem(args)}</Suspense>,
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
		const count = canvas.getAllByText("4 replies").at(-1);
		const reply = canvas.getByText(/I would keep the stop and mark it closed/u);
		await expect(first.compareDocumentPosition(count ?? first)).toBe(
			Node.DOCUMENT_POSITION_FOLLOWING,
		);
		await expect(count?.compareDocumentPosition(reply)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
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

/** Part of a thread claims no reply count, in the header or beside it. */
export const PartOfThread = meta.story({
	args: {
		thread: {
			...threadWork.discussion,
			partial: true,
			messages: threadWork.discussion.messages.slice(2),
		},
		discussion: (
			<ThreadMessages
				discussion={{
					...threadWork.discussion,
					partial: true,
					messages: threadWork.discussion.messages.slice(2),
				}}
				actors={threadPeople}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Partial thread · 3 messages shown")).toBeVisible();
		await expect(canvas.queryByText(/\d replies/u)).toBeNull();
	},
});

/** One message alone, for a link to that part. An unknown address gives nothing. */
export const OneMessage = meta.story({
	render: (args) => {
		const detail = adapter.workDetail(threadWork);
		const ts = threadWork.discussion.messages[2]?.ts ?? "";
		return (
			<Suspense>
				{detail?.renderPart(`message:${ts}`, args)}
				{detail?.renderPart("message:0", args) ?? <p>No such message</p>}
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
