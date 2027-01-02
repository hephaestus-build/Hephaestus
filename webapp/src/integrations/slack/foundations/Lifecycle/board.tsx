import { cn } from "cn";
import { AtSignIcon, ChevronRightIcon, MessageSquareLockIcon, UsersIcon } from "lucide-react";
import type {
	Availability,
	Board,
	Piece,
	Section,
} from "@/domain/integrations/contract/define-integration";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { Code } from "@/integrations/slack/components/Code";
import { Divider } from "@/integrations/slack/components/Divider";
import { Mark } from "@/integrations/slack/components/Mark";
import { Quote } from "@/integrations/slack/components/Quote";
import { messageState } from "@/integrations/slack/components/states";
import { ActivityFeed, SlackActivity, SlackTodo } from "@/integrations/slack/examples/Activity";
import { SlackCanvas, SlackList } from "@/integrations/slack/examples/Canvas";
import { HuddleInvitation, SlackHuddle } from "@/integrations/slack/examples/Huddle";
import { Brand } from "@/integrations/slack/foundations/Brand";
import {
	app,
	audio,
	broadcast,
	canvas,
	checkedCanvas,
	clip,
	details,
	discussion,
	emoji,
	ended,
	events,
	inbox,
	external,
	initial,
	inThread,
	iza,
	live,
	maps,
	messageTarget,
	replyTarget,
	nori,
	note,
	original,
	report,
	replies,
	response,
	root,
	snippet,
	tasks,
	teo,
	timeline,
	watching,
} from "@/integrations/slack/foundations/fixtures";
import { Thread, Workflow } from "@/integrations/slack/foundations/glyphs";
import { portrait, icon } from "@/integrations/slack/foundations/metrics";
import { adapter } from "@/integrations/slack/integration";
import { SlackChannel } from "@/integrations/slack/items/thread/Channel";
import { ChannelHeader } from "@/integrations/slack/items/thread/ChannelHeader";
import { SlackComposer } from "@/integrations/slack/items/thread/Composer";
import { SlackConversation } from "@/integrations/slack/items/thread/Conversation";
import { SlackFile } from "@/integrations/slack/items/thread/File";
import { MentionMatches } from "@/integrations/slack/items/thread/MentionMatches";
import {
	ReactionDetail,
	RichText,
	SlackMessage,
	SlackReactions,
	SlackReplies,
} from "@/integrations/slack/items/thread/Message";
import { Name } from "@/integrations/slack/items/thread/Name";
import { SlackPerson } from "@/integrations/slack/items/thread/Person";
import { NativeEvidence, NativePreview } from "@/integrations/slack/items/thread/Preview";
import { SlackThread } from "@/integrations/slack/items/thread/Thread";
import {
	Atlas,
	ChannelPicker,
	DirectMessage,
	Drafts,
	EmojiBurst,
	EmojiPicker,
	Jump,
	Notification,
	Phone,
	Poll,
	SideRail,
	StatusMenu,
	ThreadPanel,
	Workspace,
	Writing,
} from "./Scenes";
import s from "@/integrations/slack/foundations/Colors.module.css";

import { sources } from "@/integrations/slack/foundations/Brand/sources";
import { more } from "./more";

const example = { status: "example" } satisfies Availability;
function available(field: string): Availability {
	return { status: "available", field };
}
function needed(field: string): Availability {
	return { status: "needed", field };
}
const channelFields = available(
	"AvailableChannel.name, privateChannel; ConnectionChannel.archived",
);
const messageFields = needed("Channel message text, author and timestamp");
const threadFields = needed("Channel thread, reply count, latest reply and participants");
const reactionFields = needed("Reaction names, totals and your reactions");
const profileFields = needed("Slack profile, account type and display name");
const excerptFields = needed("Channel, author, message text, edit state, time and reply summary");
const eventFields = needed("Activity type, actor, time, channel and excerpt");
const canvasFields = needed("Canvas content, collaborators and access");
const sharedFields = needed("Channel name and external organizations");

function piecesFor(section: Section) {
	return (
		id: `SL-${number}`,
		label: string,
		source: keyof typeof sources,
		availability: Availability,
		render: Piece["render"],
		options: Pick<Piece, "note" | "wide" | "compare"> = {},
	): Piece => ({
		id,
		section,
		label,
		source: sources[source],
		availability,
		render: (register) => (
			<div data-register={register} className={cn(s.root, register === "native" && s.surface)}>
				{render(register)}
			</div>
		),
		...options,
	});
}
const brand = piecesFor("brand");
const kind = piecesFor("kinds");
const step = piecesFor("lifecycle");
const activity = piecesFor("activities");
const person = piecesFor("people");
const ref = piecesFor("references");
const evidence = piecesFor("evidence");
const scene = piecesFor("compositions");
const personal = "Retest the river route offline";
const question = { ...report, reactions: [{ emoji: emoji.eyes, count: 2 }] };
const guest = { ...nori, role: "Single-Channel Guest" as const };
const route = { ...maps, name: "river-pilot" };
const pieces = [
	brand("SL-01", "Slack", "brand", example, (r) => <Brand height={r === "native" ? 40 : 22} />),
	brand("SL-02", "Octothorpe", "brand", example, (r) => (
		<div className={s.row}>
			{(r === "native" ? [12, 16, 20, 24, 32, 40] : [12, 16, 20]).map((size) => (
				<Mark key={size} size={size} aria-hidden={false} />
			))}
		</div>
	)),
	brand(
		"SL-03",
		"Clean and Compact",
		"display",
		example,
		(r) => <SlackMessage register={r} message={{ ...initial, text: "I saved the river route." }} />,
		{ note: "Compact puts the timestamp before the name." },
	),
	brand("SL-04", "Sidebar", "sidebar", example, (r) => <SideRail register={r} />),
	brand("SL-05", "Channels, messages and tools", "tabs", example, (r) => <Atlas register={r} />, {
		note: "Original drawings follow the shapes in Slack.",
	}),
	brand(
		"SL-06",
		"Conversation header",
		"tabs",
		example,
		(r) => (
			<ChannelHeader
				channel={maps}
				register={r}
				tabs={["Files & links", "Bookmarks"]}
				members={{ people: [iza, teo, nori], count: 14 }}
			/>
		),
		{ wide: true },
	),

	kind("SL-07", "Message", "schedule", messageFields, (r) => (
		<SlackMessage message={initial} register={r} />
	)),
	kind("SL-08", "Thread", "thread", threadFields, (r) => (
		<SlackMessage message={root} register={r} />
	)),
	kind(
		"SL-09",
		"Reply in thread",
		"thread",
		threadFields,
		(r) => (
			<SlackThread
				register={r}
				thread={{ ...discussion, replies: discussion.replies.slice(0, 1) }}
			/>
		),
		{ compare: "comment", wide: true },
	),
	kind(
		"SL-10",
		"Broadcast reply",
		"broadcast",
		needed("Reply, parent excerpt and thread_broadcast subtype"),
		(r) => <SlackMessage register={r} message={broadcast} />,
	),
	kind(
		"SL-11",
		"Direct message",
		"direct",
		available("ConversationEntry.surface, text, createdAt, kind and CurrentUserView.avatarUrl"),
		(r) => (
			<SlackMessage
				register={r}
				message={{
					state: "sent",
					time: "9:08 AM",
					author: { ...iza, name: "You" },
					text: "How do I explain the steps without the recording?",
				}}
			/>
		),
		{ wide: true, note: "This read covers your own conversation with Hephaestus." },
	),
	kind("SL-12", "Group direct message", "direct", example, () => (
		<div className={s.row}>
			<Photo person={teo} size={portrait.collaborator} />
			<Photo person={nori} size={portrait.collaborator} />
			<b>Teo Bell, Nori West</b>
		</div>
	)),
	kind("SL-13", "Canvas", "canvas", canvasFields, (r) => (
		<SlackFile register={r} item={{ kind: "canvas", name: canvas.title, excerpt: canvas.text }} />
	)),
	kind(
		"SL-14",
		"List",
		"lists",
		needed("List items, assignees and due dates"),
		(r) => <SlackList title="Route checks" tasks={tasks} register={r} />,
		{ wide: true },
	),
	kind("SL-15", "Huddle", "huddle", example, (r) => (
		<HuddleInvitation register={r} from={iza} channel="maps" />
	)),
	kind("SL-16", "Audio clip", "clips", needed("Clip length, waveform and transcript"), (r) => (
		<SlackFile item={audio} register={r} />
	)),
	kind("SL-17", "Video clip", "clips", needed("Clip preview, duration and transcript"), (r) => (
		<SlackFile item={clip} register={r} />
	)),
	kind("SL-18", "File", "file", needed("File name, type and size"), (r) => (
		<SlackFile
			register={r}
			item={{ kind: "file", type: "PDF", size: "320 KB", name: "river-route.pdf" }}
		/>
	)),
	kind("SL-19", "Snippet", "snippet", needed("Snippet text, name and language"), (r) => (
		<SlackFile register={r} item={snippet} />
	)),
	kind("SL-20", "Emoji reaction", "reaction", reactionFields, (r) => (
		<SlackReactions items={root.reactions} register={r} />
	)),
	kind("SL-21", "Custom emoji", "custom", needed("Workspace emoji and reaction totals"), (r) => (
		<SlackReactions items={broadcast.reactions} register={r} />
	)),
	kind("SL-22", "Emoji picker", "reaction", example, (r) => <EmojiPicker register={r} />),
	kind("SL-23", "Emoji", "reaction", example, (r) => <EmojiBurst register={r} />),
	kind("SL-24", "Poll", "poll", example, (r) => <Poll register={r} />, {
		note: "People vote by adding reactions.",
	}),
	kind("SL-25", "Workflow", "workflow", example, (r) => (
		<SlackMessage
			register={r}
			message={{
				author: { ...app, role: "Workflow", name: "Report a map issue" },
				state: "sent",
				time: "9:01 AM",
				text: [{ kind: "bold", text: "New route report" }, "\nRiver route · 4 missing stops"],
			}}
		>
			<span className={s.meta}>
				<Workflow />
				Submitted by {iza.name}
			</span>
		</SlackMessage>
	)),
	kind("SL-26", "Only visible to you", "ephemeral", example, (r) => (
		<SlackMessage
			register={r}
			message={{
				author: app,
				notice: "Only visible to you",
				state: "sent",
				time: "9:04 AM",
				text: "You already sent this report.",
			}}
		/>
	)),

	kind("SL-131", "Add reaction", "reaction", example, (r) => (
		<SlackReactions register={r} items={[watching]} />
	)),
	kind("SL-132", "Slash commands", "reminder", example, (r) => (
		<div className={cn(s.stack, s.inset, s.paper, r === "native" && s.floating)}>
			<div className={s.row}>
				<b>/remind</b>
				<small>[#channel] [what] [when]</small>
			</div>
			<div className={s.row}>
				<b>/status</b>
				<small>Set or clear your status</small>
			</div>
		</div>
	)),

	step("SL-27", "Message field", "schedule", example, (r) => (
		<SlackComposer register={r} draft={{ kind: "message", channel: "maps" }} />
	)),
	step("SL-28", messageState.draft.label, "schedule", example, (r) => (
		<SlackComposer register={r} draft={{ kind: "draft", channel: "maps", text: original }} />
	)),
	step("SL-29", messageState.scheduled.label, "schedule", example, (r) => (
		<SlackComposer
			register={r}
			draft={{ kind: "scheduled", channel: "maps", text: original, when: "tomorrow at 8:00 AM" }}
		/>
	)),
	step("SL-30", "Reschedule", "schedule", example, (r) => (
		<SlackComposer
			register={r}
			draft={{ kind: "scheduled", channel: "maps", text: original, when: "tomorrow at 9:00 AM" }}
		/>
	)),
	step("SL-31", messageState.sent.label, "schedule", messageFields, (r) => (
		<SlackMessage register={r} message={initial} />
	)),
	step(
		"SL-32",
		"Edit message",
		"edit",
		needed("Channel message text and edit timestamp"),
		(r) => <SlackMessage register={r} message={report} />,
		{ note: "The timestamp above the message stays at the original send time." },
	),
	step(
		"SL-33",
		"Delete message",
		"delete",
		needed("Confirmed deletion of a channel message"),
		(r) => <SlackMessage register={r} message={{ state: "deleted" }} />,
		{ note: "An excerpt marks the deletion. Slack removes the original from the channel." },
	),
	step(
		"SL-34",
		"Unsend",
		"edit",
		example,
		(r) => (
			<SlackComposer
				register={r}
				focused
				draft={{ kind: "message", channel: "maps", text: original }}
			/>
		),
		{ note: "On desktop, Unsend can return a recent message to the message field." },
	),
	step("SL-35", "Reply", "thread", example, (r) => (
		<SlackComposer
			register={r}
			draft={{ kind: "reply", broadcast: false, channel: "maps", text: response.text }}
		/>
	)),
	step("SL-36", "1 reply", "thread", threadFields, (r) => (
		<SlackMessage
			register={r}
			message={{ ...report, replies: { count: 1, people: [teo], last: "today at 9:02 AM" } }}
		/>
	)),
	step("SL-37", "Also send to channel", "thread", example, (r) => (
		<SlackComposer
			register={r}
			draft={{ kind: "reply", broadcast: true, channel: "maps", text: inThread.text }}
		/>
	)),
	step(
		"SL-38",
		"Also sent to channel",
		"broadcast",
		needed("Reply and thread_broadcast subtype"),
		(r) => <SlackMessage register={r} message={inThread} />,
	),
	step("SL-39", "Get Notified about New Replies", "thread", example, (r) => (
		<SlackThread thread={{ ...discussion, replies: [], notifications: "on" }} register={r} />
	)),
	step("SL-40", "Turn Off Notifications for Replies", "thread", example, (r) => (
		<SlackThread thread={{ ...discussion, replies: [], notifications: "off" }} register={r} />
	)),
	step("SL-41", "Reactions", "reaction", reactionFields, (r) => (
		<SlackMessage register={r} message={question} />
	)),
	step("SL-42", "Add reaction", "reaction", reactionFields, (r) => (
		<SlackMessage register={r} message={{ ...report, reactions: [watching] }} />
	)),
	step("SL-43", "Huddle in progress", "huddle", example, (r) => (
		<SlackHuddle register={r} huddle={live} />
	)),
	step("SL-44", "Huddle ended", "huddle", needed("End time, duration and huddle thread"), (r) => (
		<SlackHuddle register={r} huddle={ended} />
	)),
	step("SL-45", "Create a canvas", "canvas", canvasFields, (r) => (
		<SlackCanvas register={r} canvas={canvas} />
	)),
	step("SL-46", "Edit canvas", "canvas", canvasFields, (r) => (
		<SlackCanvas register={r} canvas={checkedCanvas} />
	)),
	step("SL-47", "Add a comment", "canvas", needed("Canvas passage, author and comment"), (r) => (
		<SlackCanvas register={r} canvas={note} />
	)),
	step("SL-48", "Resolve comment", "canvas", needed("Canvas comment and resolution"), (r) => (
		<SlackCanvas register={r} canvas={{ ...note, comment: { ...note.comment, resolved: true } }} />
	)),
	step("SL-49", "Channel", "channel", channelFields, (r) => (
		<SlackChannel register={r} channel={route} />
	)),
	step("SL-50", "Archived channel", "archive", channelFields, (r) => (
		<SlackChannel register={r} channel={{ ...route, archived: true }} />
	)),
	step("SL-51", "Slack Connect", "external", sharedFields, (r) => (
		<SlackChannel register={r} channel={{ ...route, external: "Ridge Transit" }} />
	)),
	step("SL-52", "Saved", "saved", example, (r) => (
		<SlackTodo item={{ kind: "Saved", text: personal, channel: "maps" }} register={r} />
	)),
	step("SL-53", "In progress", "saved", example, (r) => (
		<SlackTodo
			item={{
				kind: "In progress",
				text: personal,
				channel: "maps",
				reminder: "Tomorrow at 9:00 AM",
			}}
			register={r}
		/>
	)),
	step(
		"SL-54",
		"Completed",
		"saved",
		example,
		(r) => <SlackTodo item={{ kind: "Completed", text: personal, channel: "maps" }} register={r} />,
		{ compare: "done" },
	),

	activity("SL-55", "Mention", "mention", eventFields, (r) => (
		<SlackActivity register={r} event={events[0]} />
	)),
	activity("SL-56", "Thread reply", "thread", eventFields, (r) => (
		<SlackActivity register={r} event={events[1]} />
	)),
	activity("SL-57", "Huddle", "huddle", eventFields, (r) => (
		<SlackActivity register={r} event={events[2]} />
	)),
	activity("SL-58", "Canvas comment", "canvas", eventFields, (r) => (
		<SlackActivity register={r} event={events[3]} />
	)),
	activity("SL-59", "Pinned message", "tabs", eventFields, (r) => (
		<SlackActivity register={r} event={events[4]} />
	)),
	activity("SL-60", "Reaction", "reaction", eventFields, (r) => (
		<SlackActivity register={r} event={events[5]} />
	)),
	activity("SL-61", "Joining a channel", "channel", eventFields, (r) => (
		<SlackActivity
			register={r}
			event={{ actor: nori, time: "8:50 AM", kind: "joined", place: "#river-pilot" }}
		/>
	)),
	activity("SL-62", "Archive channel", "archive", eventFields, (r) => (
		<SlackActivity
			register={r}
			event={{ actor: iza, time: "3:15 PM", kind: "archived", place: "#river-pilot" }}
		/>
	)),
	activity("SL-63", "Unarchive channel", "archive", eventFields, (r) => (
		<SlackActivity
			register={r}
			event={{ actor: iza, time: "3:26 PM", kind: "restored", place: "#river-pilot" }}
		/>
	)),
	activity("SL-64", "Notification", "notifications", example, (r) => <Notification register={r} />),
	activity("SL-65", "New messages", "unread", example, (r) => <Jump register={r} />),
	activity("SL-66", "Today", "unread", example, () => (
		<div className={cn(s.stack, "w-72 max-w-full")}>
			<Divider day="Today" />
			<Divider />
		</div>
	)),
	activity("SL-67", "Typing", "schedule", example, (r) => <Writing register={r} />),
	activity("SL-68", "Reminder", "reminder", example, (r) => (
		<SlackTodo
			item={{
				kind: "In progress",
				channel: "maps",
				text: "Ask about the missing stops",
				reminder: "Today at 11:00 AM",
			}}
			register={r}
		/>
	)),

	activity("SL-133", "Typing indicator", "schedule", example, () => (
		<div className={s.meta}>
			<b aria-hidden>•••</b> Several people are typing…
		</div>
	)),

	person(
		"SL-69",
		"Member",
		"types",
		profileFields,
		(r) => (
			<SlackPerson
				register={r}
				person={{
					...iza,
					role: "Member",
					title: "Route planner",
					presence: "Active",
					status: { emoji: "🚋", text: "Checking the river route" },
					localTime: "9:28 AM",
				}}
			/>
		),
		{ compare: "people" },
	),
	person("SL-70", "Workspace Admin", "types", profileFields, (r) => (
		<SlackPerson
			register={r}
			person={{
				...teo,
				role: "Workspace Admin",
				presence: "Away",
				status: { emoji: "🌴", text: "Vacationing" },
			}}
		/>
	)),
	person("SL-71", "Workspace Owner", "types", profileFields, (r) => (
		<SlackPerson
			register={r}
			person={{
				...nori,
				role: "Workspace Owner",
				presence: "Notifications paused",
				localTime: "3:28 PM",
			}}
		/>
	)),
	person("SL-72", "Single-Channel Guest", "guest", profileFields, (r) => (
		<SlackPerson register={r} person={guest} />
	)),
	person("SL-73", "Multi-Channel Guest", "guest", profileFields, (r) => (
		<SlackPerson register={r} person={{ ...iza, role: "Multi-Channel Guest" }} />
	)),
	person(
		"SL-74",
		"External person",
		"external",
		needed("Slack profile and external workspace icon"),
		(r) => <SlackPerson register={r} person={{ ...external, title: "Service designer" }} />,
	),
	person("SL-75", "Deactivated account", "types", profileFields, (r) => (
		<SlackPerson register={r} person={{ name: "Former member", role: "Deactivated account" }} />
	)),
	person("SL-76", "In a huddle", "huddle", example, (r) => (
		<SlackPerson register={r} person={{ ...teo, presence: "In a huddle" }} />
	)),
	person("SL-77", "App", "app", needed("App identity, sender and message"), (r) => (
		<SlackMessage
			register={r}
			message={{
				state: "sent",
				author: app,
				time: "9:30 AM",
				text: "All four stops match the saved route.",
			}}
		/>
	)),
	person("SL-78", "User group", "group", needed("User group handle and membership"), () => (
		<div className={s.stack}>
			<div className={s.row}>
				<UsersIcon size={icon.standard} aria-hidden />
				<b>Route planners</b>
				<span className={s.mention}>@routes</span>
			</div>
			<div className={s.row}>
				<Photo person={iza} size={portrait.inline} />
				{iza.name}
				<Photo person={nori} size={portrait.inline} />
				{nori.name}
			</div>
		</div>
	)),
	person("SL-79", "Set a status", "status", example, (r) => <StatusMenu register={r} />),
	person("SL-80", "Active and away", "status", example, () => (
		<div className={s.stack}>
			<div className={s.row}>
				<Photo person={teo} size={portrait.collaborator} presence="Active" />
				<Name person={teo} />
				<small>Active</small>
			</div>
			<div className={s.row}>
				<Photo person={nori} size={portrait.collaborator} presence="Away" />
				<Name person={nori} />
				<small>Away</small>
			</div>
		</div>
	)),

	ref("SL-81", "Workspace", "sidebar", available("WorkspaceSlackPreferences.slackTeamName"), () => (
		<div className={s.row}>
			<Mark size={icon.tool} />
			<b>Riverline</b>
		</div>
	)),
	ref("SL-82", "Public channel", "channel", channelFields, (r) => (
		<SlackChannel register={r} channel={maps} />
	)),
	ref("SL-83", "Private channel", "channel", channelFields, (r) => (
		<SlackChannel register={r} channel={{ name: "map-maintainers", visibility: "private" }} />
	)),
	ref("SL-84", "External Connections", "connect", sharedFields, (r) => (
		<SlackChannel
			register={r}
			channel={{ name: "ridge-transit", external: "Ridge Transit", visibility: "private" }}
		/>
	)),
	ref("SL-85", "Unread mentions", "notifications", example, (r) => (
		<SlackChannel register={r} channel={{ ...maps, mentions: 3 }} />
	)),
	ref("SL-86", "Channel topic", "channel", needed("Channel name, visibility and topic"), (r) => (
		<SlackChannel
			register={r}
			channel={{
				name: "transit-accessibility-and-route-planning-for-the-whole-river-district",
				visibility: "public",
				topic: "Each stop needs a name, a curb height and a step-free route.",
			}}
		/>
	)),
	ref(
		"SL-87",
		"Thread",
		"thread",
		available("ItemRef.kind, provider, label, container"),
		() => (
			<span className={s.line}>
				<span className={s.meta}>maps</span>
				<ChevronRightIcon size={icon.caret} aria-hidden />
				<Thread />
				<b>Conversation thread</b>
			</span>
		),
		{ note: "The work reference names the channel and kind. It carries no conversation text." },
	),
	ref("SL-88", "Channel link", "rich", needed("Resolved channel mention"), () => (
		<RichText text={["See ", { kind: "mention", text: "#maps" }, " for the route."]} />
	)),
	ref("SL-89", "Mention", "mention", needed("Resolved user mention"), () => (
		<RichText text={["Thanks, ", { kind: "mention", text: "@Nori West" }, "."]} />
	)),
	ref(
		"SL-90",
		"@here",
		"attention",
		example,
		() => <RichText text={[{ kind: "attention", text: "@here" }, " Who has the route open?"]} />,
		{ note: "This mention addresses active members of the channel." },
	),
	ref("SL-91", "@channel", "attention", example, () => (
		<RichText text={[{ kind: "attention", text: "@channel" }, " The river route is back."]} />
	)),
	ref(
		"SL-92",
		"@everyone",
		"attention",
		example,
		() => <RichText text={[{ kind: "attention", text: "@everyone" }, " The new map is live."]} />,
		{ note: "Slack reserves this mention for the general channel." },
	),
	ref("SL-93", "Mention yourself", "mention", example, () => (
		<div className={s.row}>
			<AtSignIcon size={icon.inline} aria-hidden />
			<span className={s.attention}>@Iza Mora</span>
			<small>you</small>
		</div>
	)),
	ref(
		"SL-94",
		"Display names",
		"mention",
		example,
		(r) => (
			<MentionMatches
				register={r}
				query="@iza"
				candidates={[
					{ ...iza, title: "Route planning" },
					{ name: "Iza Mora", title: "Service design", photo: nori.photo },
				]}
			/>
		),
		{ note: "Two members use the same display name." },
	),
	ref(
		"SL-95",
		"Private channel link",
		"rich",
		example,
		() => (
			<div className={s.meta}>
				<MessageSquareLockIcon size={icon.standard} aria-hidden />
				private channel
			</div>
		),
		{ note: "The viewer lacks access to the channel name." },
	),
	ref(
		"SL-96",
		"Message unavailable",
		"event",
		example,
		(r) => <SlackMessage message={{ state: "unavailable" }} register={r} />,
		{ note: "Missing access does not establish a deletion." },
	),
	ref(
		"SL-97",
		"Message subtype",
		"event",
		example,
		(r) => (
			<SlackMessage message={{ state: "unknown", label: "Unknown message subtype" }} register={r} />
		),
		{ note: "A new subtype keeps its own label." },
	),
	ref("SL-98", "Emoji code", "reaction", example, () => (
		<span className={s.line}>
			<code>:tada:</code>
			<ChevronRightIcon size={icon.meta} aria-hidden />🎉
		</span>
	)),

	evidence(
		"SL-99",
		"Edited message",
		"edit",
		available(
			"ConversationEntry.surface, kind, editedAt, createdAt, text and CurrentUserView.avatarUrl",
		),
		(r) => (
			<SlackMessage
				register={r}
				message={{
					author: { ...iza, name: "You" },
					state: "edited",
					time: "9:11 AM",
					text: "Which steps reproduce this after a reload?",
				}}
			/>
		),
		{ wide: true, note: "The edited question uses your account photo when available." },
	),
	evidence(
		"SL-100",
		"Deleted message",
		"delete",
		available("ConversationEntry.surface, deleted"),
		(r) => <SlackMessage register={r} message={{ state: "deleted" }} />,
		{ note: "The conversation keeps the position of a deleted message." },
	),
	evidence(
		"SL-101",
		"Thread replies",
		"thread",
		available("ConversationEntry.thread.replyCount, lastReplyAt"),
		(r) => <SlackReplies register={r} replies={{ count: 2, last: "today at 9:19 AM" }} />,
		{ note: "The summary covers replies in your conversation with Hephaestus." },
	),
	evidence("SL-102", "Thread participants", "thread", threadFields, (r) => (
		<SlackReplies register={r} replies={replies} />
	)),
	evidence(
		"SL-103",
		"Reaction details",
		"count",
		reactionFields,
		(r) => (
			<ReactionDetail
				register={r}
				reaction={{ emoji: emoji.eyes, count: 12 }}
				names={[iza.name, teo.name]}
			/>
		),
		{ note: "Slack can return a total with only some names." },
	),
	evidence("SL-104", "Reactions", "count", reactionFields, (r) => (
		<SlackReactions
			register={r}
			items={[
				watching,
				{ emoji: emoji.thanks, count: 2 },
				{ emoji: emoji.heart, count: 5 },
				{ emoji: emoji.checked, count: 3 },
				{ emoji: emoji.tram, count: 1 },
				{ emoji: emoji.tada, count: 1234 },
				{ emoji: emoji.plus, count: 8, mine: true },
			]}
		/>
	)),
	evidence(
		"SL-105",
		"Pinned by you",
		"tabs",
		needed("Who pinned the message, its content and author"),
		(r) => <SlackMessage register={r} message={{ ...broadcast, notice: { pinnedBy: "you" } }} />,
	),
	evidence("SL-106", "Saved message", "saved", example, (r) => (
		<SlackMessage register={r} message={{ ...details, notice: "Saved" }} />
	)),
	evidence(
		"SL-107",
		"Block quote",
		"format",
		needed("Formatted channel message and quoted passage"),
		(r) => (
			<SlackMessage register={r} message={{ ...response, text: "This part matters most." }}>
				<Quote>The map opens before the route finishes loading.</Quote>
			</SlackMessage>
		),
	),
	evidence("SL-108", "Inline code", "format", messageFields, (r) => (
		<SlackMessage register={r} message={details} />
	)),
	evidence("SL-109", "Code block", "format", messageFields, (r) => (
		<SlackMessage
			register={r}
			message={{ ...details, text: "Read the stops before you draw the line." }}
		>
			<Code block text={snippet.text} />
		</SlackMessage>
	)),
	evidence("SL-110", "Formatting", "format", needed("Rich text elements and styles"), (r) => (
		<SlackMessage
			register={r}
			message={{
				...response,
				text: [
					{ kind: "bold", text: "River route" },
					"\n",
					{ kind: "strike", text: "Five stops" },
					" Four stops, ",
					{ kind: "italic", text: "in order" },
					".",
				],
			}}
		/>
	)),
	evidence(
		"SL-111",
		"Forwarded message",
		"forward",
		needed("Forwarded content and original location"),
		(r) => (
			<SlackMessage register={r} message={{ ...details, text: "This is the report I meant." }}>
				<div className={s.quote}>
					<SlackMessage register={r} message={report} />
					<small>Posted in #maps</small>
				</div>
			</SlackMessage>
		),
	),
	evidence(
		"SL-112",
		"Link preview",
		"link",
		needed("Link preview site, title and description"),
		(r) => (
			<SlackFile
				register={r}
				item={{
					kind: "link",
					site: "Riverline",
					title: "Four stops along the river",
					description: "Quarry, Mill, Pier and Ridge. Service runs every 15 minutes.",
				}}
			/>
		),
	),
	evidence("SL-113", "View only", "access", canvasFields, (r) => (
		<SlackCanvas register={r} canvas={{ ...canvas, access: "View only" }} />
	)),
	evidence(
		"SL-114",
		"Version history",
		"history",
		needed("Canvas version, author, timestamp and passage"),
		(r) => (
			<SlackCanvas
				register={r}
				canvas={{ ...canvas, revision: { editor: iza, time: "Today at 9:16 AM" } }}
			/>
		),
	),
	evidence(
		"SL-115",
		"Message text",
		"rich",
		example,
		(r) => (
			<SlackMessage
				register={r}
				message={{ ...initial, text: "هل تظهر المحطات الأربع بعد إعادة تحميل الخريطة؟" }}
			/>
		),
		{ note: "The message direction follows its text." },
	),
	evidence(
		"SL-116",
		"Message excerpt",
		"event",
		excerptFields,
		(r) => <NativeEvidence {...replyTarget} register={r} />,
		{ wide: true, note: "Teo wrote this reply. Iza started the thread." },
	),
	evidence(
		"SL-117",
		"Message link",
		"rich",
		example,
		(r) => (
			<SlackMessage
				register={r}
				message={{
					...response,
					text: "<@U00EXAMPLE> <https://river.example/route|Open route> <b>safe</b>",
				}}
			/>
		),
		{ note: "Unresolved text stays literal." },
	),
	evidence(
		"SL-118",
		"Original message deleted",
		"delete",
		needed("Deleted parent and accessible thread replies"),
		(r) => (
			<SlackThread
				register={r}
				thread={{
					channel: "maps",
					root: { state: "deleted" },
					replies: discussion.replies.slice(0, 1),
				}}
			/>
		),
	),

	scene(
		"SL-119",
		"Thread row",
		"thread",
		threadFields,
		(r) => <SlackMessage message={root} register={r} />,
		{ wide: true },
	),
	scene("SL-120", "Thread", "thread", threadFields, (r) => <ThreadPanel register={r} />, {
		wide: true,
	}),
	scene("SL-121", "Message preview", "event", excerptFields, (r) => (
		<div className={cn(r === "native" && [s.paper, s.inset, s.floating])}>
			<NativePreview {...messageTarget} register={r} />
		</div>
	)),
	scene(
		"SL-122",
		"Channel history",
		"thread",
		example,
		(r) => (
			<SlackConversation
				channel={maps}
				tabs={["Files & links", "Pins"]}
				entries={timeline}
				register={r}
			/>
		),
		{ wide: true, note: "The team reproduces the bug, saves the route and confirms the fix." },
	),
	scene(
		"SL-123",
		"Activity",
		"activity",
		example,
		(r) => <ActivityFeed items={inbox} register={r} />,
		{ wide: true },
	),
	scene("SL-124", "Activity · All caught up", "activity", example, (r) => (
		<ActivityFeed items={[]} register={r} />
	)),
	scene("SL-125", "Slack for mobile", "display", example, (r) => <Phone register={r} />, {
		wide: true,
	}),
	scene("SL-126", "Slack for desktop", "sidebar", example, (r) => <Workspace register={r} />, {
		wide: true,
	}),
	scene("SL-127", "Drafts & sent", "schedule", example, (r) => <Drafts register={r} />, {
		wide: true,
	}),
	scene(
		"SL-128",
		"Slack Connect channel",
		"connect",
		example,
		(r) => (
			<SlackConversation
				register={r}
				channel={{ name: "ridge-transit", external: "Ridge Transit" }}
				tabs={["Files & links"]}
				entries={[
					{
						id: "share",
						kind: "message",
						message: { ...initial, text: "Can you check the route on your side?" },
					},
					{
						id: "external",
						kind: "message",
						message: { ...response, author: external, text: "I still see all four stops." },
					},
				]}
			>
				<SlackComposer register={r} draft={{ kind: "message", channel: "ridge-transit" }} />
			</SlackConversation>
		),
		{ wide: true },
	),
	scene(
		"SL-129",
		"Huddle thread",
		"huddle",
		example,
		(r) => (
			<div className={s.stack}>
				<SlackHuddle huddle={ended} register={r} />
				<SlackMessage
					register={r}
					message={{
						author: nori,
						state: "sent",
						time: "9:09 AM",
						text: "Follow the purple line.",
					}}
				>
					<SlackFile item={clip} register={r} />
				</SlackMessage>
			</div>
		),
		{ wide: true },
	),
	scene(
		"SL-130",
		"Canvas and comments",
		"canvas",
		example,
		(r) => <SlackCanvas register={r} canvas={{ ...note, access: "Can comment", tasks }} />,
		{ wide: true },
	),
	scene(
		"SL-134",
		"Direct message with Hephaestus",
		"direct",
		example,
		(r) => <DirectMessage register={r} />,
		{ wide: true },
	),
	scene("SL-135", "Channels", "channel", channelFields, (r) => <ChannelPicker register={r} />, {
		note: "The channel picker distinguishes private and archived channels.",
	}),
	...more,
] satisfies Piece[];

export const board = {
	adapter,
	prefix: "SL",
	summary:
		"A saved route loses four stops. Follow #maps from the first report to a fix that survives a reload.",
	pieces,
	flows: [
		{
			label: "Drafts, scheduling and delivery",
			transitions: [
				{ from: "SL-27", to: "SL-28", cause: "Iza writes a question and leaves the channel." },
				{ from: "SL-28", to: "SL-29", cause: "Iza schedules the question for tomorrow." },
				{ from: "SL-29", to: "SL-30", cause: "Iza moves delivery back an hour." },
				{ from: "SL-30", to: "SL-31", cause: "Slack sends the question at 9:00 AM." },
				{ from: "SL-29", to: "SL-28", cause: "Iza cancels the schedule and keeps the draft." },
				{ from: "SL-28", to: "SL-27", cause: "Iza deletes the draft." },
			],
		},
		{
			label: "Edit, delete or unsend",
			transitions: [
				{ from: "SL-31", to: "SL-32", cause: "Iza adds the step that triggers the bug." },
				{ from: "SL-32", to: "SL-33", cause: "Iza deletes the question." },
				{ from: "SL-31", to: "SL-34", cause: "Iza unsends the message within 15 seconds." },
				{ from: "SL-34", to: "SL-31", cause: "Iza sends the question again." },
			],
		},
		{
			label: "Thread and channel",
			transitions: [
				{ from: "SL-35", to: "SL-36", cause: "Teo sends the first reply in the thread." },
				{ from: "SL-36", to: "SL-37", cause: "After the fix, Teo selects the channel too." },
				{ from: "SL-37", to: "SL-38", cause: "Teo sends the result to both places." },
				{
					from: "SL-38",
					to: "SL-10",
					cause: "Slack shows the reply with its parent in the channel.",
				},
				{ from: "SL-39", to: "SL-40", cause: "Nori turns off notifications for this thread." },
				{ from: "SL-40", to: "SL-39", cause: "Nori turns notifications back on." },
			],
		},
		{
			label: "Your reaction",
			transitions: [
				{ from: "SL-41", to: "SL-42", cause: "You add the same reaction as two teammates." },
				{ from: "SL-42", to: "SL-41", cause: "You remove your reaction." },
			],
		},
		{
			label: "Huddle and thread",
			transitions: [
				{ from: "SL-15", to: "SL-43", cause: "Teo joins Iza and Nori in the huddle." },
				{ from: "SL-43", to: "SL-44", cause: "The last person leaves the huddle." },
			],
		},
		{
			label: "Canvas and comments",
			transitions: [
				{ from: "SL-45", to: "SL-46", cause: "Nori adds the offline steps." },
				{ from: "SL-46", to: "SL-47", cause: "Teo comments on the highlighted sentence." },
				{ from: "SL-47", to: "SL-48", cause: "Iza resolves the comment after checking the order." },
			],
		},
		{
			label: "Channel history and access",
			transitions: [
				{ from: "SL-49", to: "SL-50", cause: "Iza archives the pilot channel." },
				{ from: "SL-50", to: "SL-49", cause: "Iza unarchives the channel." },
				{ from: "SL-49", to: "SL-51", cause: "Ridge Transit accepts an invitation to join." },
				{ from: "SL-51", to: "SL-49", cause: "A channel manager removes Ridge Transit." },
			],
		},
		{
			label: "Saved and To-dos",
			transitions: [
				{
					from: "SL-52",
					to: "SL-53",
					cause: "You make the saved message a to-do and add a reminder.",
				},
				{ from: "SL-53", to: "SL-54", cause: "You mark the to-do complete." },
				{ from: "SL-53", to: "SL-52", cause: "You move the to-do back to Saved." },
			],
		},
		{
			label: "Activity layout and bulk selection",
			transitions: [
				{ from: "SL-123", to: "SL-181", cause: "Teo switches Activity to Dense." },
				{ from: "SL-181", to: "SL-182", cause: "Teo selects the three unread notifications." },
				{ from: "SL-182", to: "SL-181", cause: "Teo deselects all three notifications." },
				{ from: "SL-181", to: "SL-123", cause: "Teo goes back to Detailed." },
			],
		},
		{
			label: "Workflow report",
			transitions: [
				{ from: "SL-171", to: "SL-173", cause: "Iza clears the description and submits the form." },
				{ from: "SL-173", to: "SL-171", cause: "Iza describes the missing stops." },
				{ from: "SL-171", to: "SL-176", cause: "Iza closes the form with unsaved edits." },
				{ from: "SL-176", to: "SL-171", cause: "Iza cancels and returns to the report." },
				{ from: "SL-171", to: "SL-174", cause: "Iza submits the report." },
				{ from: "SL-174", to: "SL-175", cause: "The app confirms delivery." },
				{ from: "SL-175", to: "SL-170", cause: "The team opens the report in #maps." },
			],
		},
	],
} satisfies Board;
