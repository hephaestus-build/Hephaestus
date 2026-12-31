import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ThreadFacts } from "./ThreadFacts";
import { threadPage } from "./work-fixtures";

const { messages } = threadPage.thread;
const thread = { messages, incomplete: false, hasEarlier: false };
const channel = { name: "#route-planning", visibility: "public" } as const;
const meta = preview.meta({
	component: ThreadFacts,
	args: { thread, channel },
	render: (args) => (
		<div className="max-w-64">
			<ThreadFacts {...args} />
		</div>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const facts = canvas.getByLabelText("Thread details");
		await expect(within(facts).getByText("route-planning")).toBeVisible();
		await expect(within(facts).getByText("4")).toBeVisible();
		await expect(within(facts).getByText("41 minutes ago")).toBeVisible();
		await expect(within(facts).getAllByRole("listitem")).toHaveLength(3);
		await expect(within(facts).getAllByText("Maya Okafor")).toHaveLength(2);
	},
});

/** Part of a thread proves no reply count, no last reply, and no full list of people. */
export const PartialThread = meta.story({
	args: { thread: { ...thread, incomplete: true, messages: messages.slice(1, 3) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("route-planning")).toBeVisible();
		await expect(canvas.queryByText("Replies")).toBeNull();
		await expect(canvas.queryByText("Started by")).toBeNull();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** Messages without a name do not say how many people wrote them. */
export const UnknownAccounts = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		channel: {
			name: "#a-channel-with-a-long-name-for-winter-route-planning",
			visibility: "private",
		},
		thread: { ...thread, messages: messages.map((message) => ({ ...message, author: undefined })) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Accounts without a name")).toBeVisible();
		await expect(canvas.getByText("Unknown account")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Nothing = meta.story({
	args: {
		channel: undefined,
		thread: { ...thread, incomplete: true, messages: messages.slice(1, 2) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Thread details")).toBeNull();
	},
});
