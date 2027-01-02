import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { CONVERSATIONS, MATCHES } from "./activity-fixtures";
import { ConversationList } from "./ConversationList";

const paging = { hasMore: false, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: ConversationList,
	args: {
		workspaceSlug: "acme",
		state: { status: "ready", conversations: CONVERSATIONS },
		changing: false,
		onSearch: fn(),
		onNew: fn(),
		onArchiveChange: fn(),
	},
});

/** The main conversation stays. Every other one can be archived, and an archived one reopened. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const rows = within(canvas.getByRole("list", { name: "Conversations" })).getAllByRole(
			"listitem",
		);
		await expect(rows).toHaveLength(3);
		await expect(canvas.getByRole("link", { name: "Main conversation" })).toHaveAttribute(
			"href",
			expect.stringContaining("/w/acme/conversation?conversation=main"),
		);
		await expect(canvas.queryByRole("button", { name: /Main conversation/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Archive Conversation 2" }));
		await expect(args.onArchiveChange).toHaveBeenCalledOnce();
		await expect(args.onArchiveChange).toHaveBeenCalledWith(CONVERSATIONS[1]);
		await expect(rows[2]).toHaveTextContent("Archived");
		await expect(canvas.getByRole("button", { name: "Reopen Conversation 3" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "New conversation" }));
		await expect(args.onNew).toHaveBeenCalledOnce();
	},
});

/** The search sends the words without the spaces around them. */
export const Searching = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(
			canvas.getByRole("searchbox", { name: "Search your messages" }),
			" flaky test {Enter}",
		);
		await expect(args.onSearch).toHaveBeenCalledOnce();
		await expect(args.onSearch).toHaveBeenCalledWith("flaky test");
	},
});

/** A match shows when the message was sent, not its words. A message in Slack has no place here to open. */
export const SearchResults = meta.story({
	args: {
		search: { term: "flaky test", state: { status: "ready", matches: MATCHES, ...paging } },
	},
	play: async ({ args, canvas, userEvent }) => {
		const results = within(canvas.getByRole("region", { name: "Search results" }));
		await expect(results.getByRole("status")).toHaveTextContent(
			"3 messages with “flaky test”. Open one to read it.",
		);
		const rows = results.getAllByRole("listitem");
		const links = results.getAllByRole("link", { name: /^Message of /u });
		await expect(links).toHaveLength(2);
		await expect(links[0]).toHaveAttribute("href", expect.stringContaining("entry=a3f1c2d4"));
		await expect(rows[2]).toHaveTextContent(/^Slack · /u);
		await userEvent.click(results.getByRole("button", { name: "Close results" }));
		await expect(args.onSearch).toHaveBeenCalledOnce();
		await expect(args.onSearch).toHaveBeenCalledWith("");
	},
});

export const MoreMatches = meta.story({
	args: {
		search: {
			term: "test",
			state: { status: "ready", matches: MATCHES, ...paging, hasMore: true },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("3 messages so far with “test”.");
		await userEvent.click(canvas.getByRole("button", { name: /more messages/iu }));
		await expect(paging.onLoadMore).toHaveBeenCalled();
	},
});

export const NoMatch = meta.story({
	args: { search: { term: "kubernetes", state: { status: "ready", matches: [], ...paging } } },
	play: async ({ canvas }) => {
		const results = within(canvas.getByRole("region", { name: "Search results" }));
		await expect(results.getByRole("status")).toHaveTextContent("No message has “kubernetes”.");
		await expect(results.queryByRole("list")).toBeNull();
	},
});

export const SearchRunning = meta.story({
	args: { search: { term: "flaky test", state: { status: "loading" } } },
	play: async ({ canvas }) => {
		await canvas.findByText("Searching your messages…");
	},
});

export const CouldNotSearch = meta.story({
	args: {
		search: {
			term: "flaky test",
			state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not search your messages")).toBeVisible();
		// The conversations are a read of their own and stay.
		await expect(canvas.getByRole("list", { name: "Conversations" })).toBeVisible();
	},
});

export const CouldNotChange = meta.story({
	args: { changeError: new Error("offline") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not change your conversations")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", conversations: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No conversation yet")).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: "New conversation" })).toHaveLength(1);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading conversations…");
	},
});

export const CouldNotLoad = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your conversations")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const ResultsOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		search: {
			term: "a long question about the reconciliation batch scheduler and its flaky test",
			state: { status: "ready", matches: MATCHES, ...paging },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "New conversation" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
