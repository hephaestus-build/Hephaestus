import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ACTIVITY_ENTRIES, CONVERSATIONS, NOTES, TOOLS } from "./activity-fixtures";
import { ActivityLog } from "./ActivityLog";
import { ConnectedTools } from "./ConnectedTools";
import { ConversationList } from "./ConversationList";
import { HephaestusActivityPage } from "./HephaestusActivityPage";
import { PersonalNotes } from "./PersonalNotes";

const meta = preview.meta({
	component: HephaestusActivityPage,
	tags: ["page"],
	decorators: [withStandardPage],
	args: {
		back: <PageBackLink render={<a href="?conversation" />}>Back to Conversation</PageBackLink>,
		activity: (
			<ActivityLog
				workspaceSlug="acme"
				state={{
					status: "ready",
					entries: ACTIVITY_ENTRIES,
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: fn(),
				}}
			/>
		),
		conversations: (
			<ConversationList
				workspaceSlug="acme"
				state={{ status: "ready", conversations: CONVERSATIONS }}
				changing={false}
				onSearch={fn()}
				onNew={fn()}
				onArchiveChange={fn()}
			/>
		),
		notes: (
			<PersonalNotes
				state={{ status: "ready", notes: NOTES }}
				onSave={fn(async () => true)}
				onDelete={fn()}
			/>
		),
		tools: <ConnectedTools state={{ status: "ready", tools: TOOLS }} />,
	},
});

/** The page says what it is for, leads back to the conversation, and opens on what happened. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Hephaestus activity" })).toBeVisible();
		await expect(
			canvas.getByText(/What Hephaestus did in your private conversation/u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to Conversation" })).toBeVisible();
		await expect(canvas.getByRole("tab", { name: "Activity" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByText("Hephaestus did not finish")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Notes" }));
		const notes = within(canvas.getByRole("tabpanel", { name: "Notes" }));
		await expect(notes.getByText("Written by Hephaestus")).toBeVisible();
	},
});

export const Conversations = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Conversations" }));
		await expect(canvas.getByRole("link", { name: "Main conversation" })).toBeVisible();
	},
});

export const Tools = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Tools" }));
		await expect(canvas.getByRole("list", { name: "Connected tools" })).toBeVisible();
	},
});

export const NotesOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Notes" }));
		await expect(canvas.getByRole("button", { name: "Add note" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Activity, newest first" })).toBeVisible();
	},
});
