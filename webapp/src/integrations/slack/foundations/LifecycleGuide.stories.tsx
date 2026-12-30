import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { Mark } from "@/integrations/slack/components/Mark";
import { State } from "@/integrations/slack/components/State";
import { ActivityFeed, SlackActivity, SlackTodo } from "@/integrations/slack/examples/Activity";
import { SlackCanvas, SlackList } from "@/integrations/slack/examples/Canvas";
import { SlackHuddle } from "@/integrations/slack/examples/Huddle";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import { board } from "@/integrations/slack/foundations/Lifecycle/board";
import {
	discussion,
	maps,
	messageTarget,
	root,
	report,
	timeline,
} from "@/integrations/slack/foundations/Lifecycle/examples";
import {
	ChannelPicker,
	DirectMessage,
	Notification,
	Phone,
	Workspace,
} from "@/integrations/slack/foundations/Lifecycle/Scenes";
import { SlackChannel } from "@/integrations/slack/items/thread/Channel";
import { SlackComposer } from "@/integrations/slack/items/thread/Composer";
import { SlackConversation } from "@/integrations/slack/items/thread/Conversation";
import { SlackFile } from "@/integrations/slack/items/thread/File";
import {
	SlackMessage,
	SlackReactions,
	SlackReplies,
} from "@/integrations/slack/items/thread/Message";
import { SlackPerson } from "@/integrations/slack/items/thread/Person";
import { NativeEvidence, NativePreview } from "@/integrations/slack/items/thread/Preview";
import { SlackThread } from "@/integrations/slack/items/thread/Thread";
import { checkBoard } from "@/stories/integrations/contrast";
import { ProviderBoard } from "@/stories/integrations/ProviderBoard";
import { Brand } from "./Brand";
import { Pair } from "./ThemePair";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

const meta = preview.meta({
	component: SlackMessage,
	args: { message: root, register: "native" },
	subcomponents: {
		NativePreview,
		NativeEvidence,
		SlackPerson,
		Mark,
		Brand,
		SlackReplies,
		SlackReactions,
		SlackThread,
		SlackChannel,
		SlackHuddle,
		SlackComposer,
		SlackCanvas,
		SlackList,
		SlackFile,
		SlackTodo,
		SlackConversation,
		ActivityFeed,
		SlackActivity,
	},
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Follow a Slack message from the first draft to delivery, edits, thread replies and deletion.",
			},
		},
	},
});

export const Board = meta.story({
	render: () => <ProviderBoard board={board} />,
	play: checkBoard,
});
export const WorkAndState = meta.story({
	render: () => (
		<div className={d.page}>
			<p>
				A message can start a thread. Keep the question, reactions and reply count together. Use the
				compact row when space is limited.
			</p>
			<Pair>
				<Brand height={26} />
				<SlackMessage message={root} />
				<SlackMessage register="compact" message={report} />
				<div className={d.tokens}>
					<State value="draft" />
					<State value="scheduled" />
					<State value="sent" />
					<State value="edited" />
				</div>
			</Pair>
			<p>
				Show a deletion only when the source confirms it. Someone who loses access can also see a
				missing message.
			</p>
		</div>
	),
});
export const Message = meta.story({
	parameters: { layout: "padded" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("4 replies")).toBeVisible();
		await expect(canvas.getByText("(edited)")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "eyes" }).parentElement).toHaveTextContent(
			"3 including you",
		);
	},
});
export const Compact = meta.story({
	args: { register: "compact" },
	parameters: { layout: "padded" },
});
export const Unavailable = meta.story({
	args: { message: { state: "unavailable" } },
	parameters: { layout: "padded" },
});
export const Deleted = meta.story({
	render: () => (
		<NativeEvidence
			to={{ ...messageTarget.to, state: { code: "DELETED", name: "Deleted" } }}
			facts={messageTarget.facts}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This message was deleted.")).toBeVisible();
		await expect(canvas.queryByText(/saved stops/u)).toBeNull();
		await expect(canvas.queryByText("Iza Mora")).toBeNull();
	},
});
export const Removed = meta.story({
	render: () => (
		<NativePreview
			to={{ ...messageTarget.to, availability: "REMOVED" }}
			facts={messageTarget.facts}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Removed")).toBeVisible();
		await expect(canvas.queryByText(/saved stops/u)).toBeNull();
	},
});
export const UnknownState = meta.story({
	render: () => (
		<NativeEvidence
			to={{ ...messageTarget.to, state: { code: "ADDITIONAL_STATE", name: "Additional state" } }}
			facts={{
				...messageTarget.facts,
				evidence: { kind: "message", text: "<strong>Four stops</strong>" },
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Additional state")).toBeVisible();
		await expect(canvas.getByText("<strong>Four stops</strong>")).toBeVisible();
		await expect(canvas.queryByText("(edited)")).toBeNull();
	},
});
export const EmptyActivity = meta.story({ render: () => <ActivityFeed items={[]} /> });
export const Thread = meta.story({
	render: ({ register }) => <SlackThread thread={discussion} register={register} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("4 replies")).toBeVisible();
		await expect(canvas.getByText("Also sent to")).toHaveTextContent("#maps");
	},
});
export const FullDay = meta.story({
	render: ({ register }) => (
		<SlackConversation
			register={register}
			channel={maps}
			entries={timeline}
			tabs={["Files & links", "Pins"]}
		/>
	),
});
export const Desktop = meta.story({
	render: ({ register }) => <Workspace register={register} />,
});
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: ({ register }) => <Phone register={register} />,
	play: async ({ canvasElement }) => {
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(canvasElement.clientWidth);
	},
});
export const DarkThread = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: ({ register }) => (
		<div className="dark bg-background p-2">
			<SlackThread thread={discussion} register={register} />
		</div>
	),
});

export const ThreadExcerpt = meta.story({
	render: () => (
		<NativeEvidence
			to={{
				...messageTarget.to,
				kind: "chat.thread",
				noun: { one: "Thread", many: "Threads" },
				state: undefined,
			}}
			facts={{
				...messageTarget.facts,
				evidence: { kind: "message", text: "It only happens offline." },
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Iza Mora")).toBeNull();
		await expect(canvas.queryByText("Author")).toBeNull();
		await expect(canvas.getByText("It only happens offline.")).toBeVisible();
	},
});
export const MentorAnswer = meta.story({
	render: ({ register }) => <DirectMessage register={register} />,
});
export const Channels = meta.story({
	render: ({ register }) => <ChannelPicker register={register} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Archived")).toBeVisible();
		await expect(
			canvas.getByText("Private channel").parentElement?.parentElement,
		).toHaveTextContent("route-testing");
	},
});

export const MentionNotification = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: ({ register }) => <Notification register={register} />,
	play: async ({ canvas }) => {
		const icon = canvas.getByText("1").parentElement;
		await expect(icon).toBeVisible();
		await expect(icon?.scrollWidth).toBe(icon?.clientWidth);
	},
});

export const NativeMessage = meta.story({
	render: ({ register }) => <NativeEvidence register={register} {...messageTarget} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("#maps")).toBeVisible();
		await expect(canvas.getByText("Iza Mora")).toBeVisible();
		await expect(canvas.getByText("9:00 AM")).toBeVisible();
		await expect(canvas.getByText("4 replies")).toBeVisible();
		await expect(canvas.getByText("Last reply at 9:26 AM")).toBeVisible();
		await expect(canvas.queryByText("Message")).toBeNull();
		await expect(canvas.queryByText("Route report")).toBeNull();
		await expect(canvas.queryByText("Lost stops")).toBeNull();
	},
});

const references = [
	["Message display", sources.display],
	["Editing and deletion", sources.edit],
	["Reactions", sources.reaction],
	["Slack Connect", sources.connect],
	["Threads", sources.thread],
	["Activity", sources.activity],
	["Mentions", sources.mention],
	["Channel tabs", sources.tabs],
	["To-dos", sources.saved],
	["Huddles", sources.huddle],
	["Block Kit", sources.blocks],
	["Button styles", sources.button],
	["Rich text", sources.richText],
	["Brand", sources.brand],
	["Dark mode", sources.dark],
] as const;

export const Sources = meta.story({
	render: () => (
		<div className={d.page}>
			<p>
				We compared public examples and measured the message layout in December 2026. Other
				dimensions, control states and shadows are estimates.
			</p>
			<div className={d.bar}>
				{references.map(([label, href]) => (
					<InlineLink key={label} href={href} external tone="prose">
						{label}
					</InlineLink>
				))}
			</div>
		</div>
	),
});
