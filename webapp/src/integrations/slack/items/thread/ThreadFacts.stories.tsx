import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ThreadFacts } from "./ThreadFacts";
import { threadPeople, threadWork } from "./work-example";

const { discussion } = threadWork;
const channel = { name: "#route-planning", visibility: "public" } as const;
const meta = preview.meta({
	component: ThreadFacts,
	args: { discussion, actors: threadPeople, channel },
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
	args: { discussion: { ...discussion, partial: true, messages: discussion.messages.slice(1, 3) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("route-planning")).toBeVisible();
		await expect(canvas.queryByText("Replies")).toBeNull();
		await expect(canvas.queryByText("Started by")).toBeNull();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const UnknownAccounts = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		actors: [],
		channel: {
			name: "#a-channel-with-a-long-name-for-winter-route-planning",
			visibility: "private",
		},
		discussion: {
			...discussion,
			messages: discussion.messages.map((message) => ({ ...message, authorName: undefined })),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 unknown accounts")).toBeVisible();
		await expect(canvas.getByText("Unknown account")).toBeVisible();
		await expect(canvas.queryByText(/U07/u)).toBeNull();
		await expectNoPageOverflow();
	},
});

export const Nothing = meta.story({
	args: {
		channel: undefined,
		discussion: { ...discussion, partial: true, messages: discussion.messages.slice(1, 2) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Thread details")).toBeNull();
	},
});
