import mentorIcon from "@docs-brand/slack-app-icon-512.png";
import { cn } from "cn";
import {
	ArrowDownIcon,
	BatteryFullIcon,
	BellIcon,
	ChevronDownIcon,
	ChevronLeftIcon,
	EllipsisIcon,
	HomeIcon,
	SearchIcon,
	SignalIcon,
	SmileIcon,
	SparklesIcon,
	WifiIcon,
} from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { Divider } from "@/integrations/slack/components/Divider";
import { Emoji } from "@/integrations/slack/components/Emoji";
import { Mark } from "@/integrations/slack/components/Mark";
import {
	broadcast,
	discussion,
	emoji,
	external,
	iza,
	maps,
	nori,
	original,
	root,
	teo,
	watching,
} from "@/integrations/slack/foundations/fixtures";
import {
	Canvas,
	Channel,
	Connect,
	Huddle,
	Later,
	List,
	Message,
	Pin,
	Private,
	Reaction,
	Schedule,
	Thread,
	Todo,
	Workflow,
	Write,
} from "@/integrations/slack/foundations/glyphs";
import { icon, portrait } from "@/integrations/slack/foundations/metrics";
import { channelInfo, SlackChannel } from "@/integrations/slack/items/thread/Channel";
import { SlackComposer } from "@/integrations/slack/items/thread/Composer";
import { SlackConversation } from "@/integrations/slack/items/thread/Conversation";
import { SlackMessage } from "@/integrations/slack/items/thread/Message";
import { SlackThread } from "@/integrations/slack/items/thread/Thread";
import b from "./scenes.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

interface View {
	register: Register;
}

export function SideRail({ register }: View) {
	return (
		<div data-register={register} className={cn(s.root, b.rail)}>
			<div className={b.workspace}>
				Riverline <ChevronDownIcon size={icon.standard} aria-hidden />
				<Write size={icon.tool} />
			</div>
			<div>
				<Thread />
				Threads
			</div>
			<div>
				<Write />
				Drafts &amp; sent
			</div>
			<div>
				<Later />
				Saved
			</div>
			<div className={b.group}>
				<ChevronDownIcon size={icon.caret} aria-hidden />
				Channels
			</div>
			<div>
				<Channel />
				<span className="sr-only">Public channel, unread</span>
				<b>announcements</b>
				<span className={b.counter}>
					3<span className="sr-only"> mentions</span>
				</span>
			</div>
			<div className={b.current}>
				<span className="sr-only">Current public channel</span>
				<Channel />
				maps
			</div>
			<div>
				<Private />
				<span className="sr-only">Private channel</span>
				map-maintainers
			</div>
			<div>
				<Channel />
				<span className="sr-only">Public channel, unread</span>
				<b>river-routes</b>
			</div>
			<div className={b.group}>
				<ChevronDownIcon size={icon.caret} aria-hidden />
				External Connections
			</div>
			<div>
				<Connect />
				<span className="sr-only">Slack Connect</span>
				ridge-transit
			</div>
			<div className={b.group}>
				<ChevronDownIcon size={icon.caret} aria-hidden />
				Direct messages
			</div>
			<div>
				<Photo person={iza} size={portrait.inline} presence="Active" />
				Iza Mora <span>you</span>
			</div>
			<div>
				<Photo person={nori} size={portrait.inline} presence="Away" />
				Nori West 🌴
			</div>
			<div>
				<Photo person={external} size={portrait.inline} />
				Teo Bell
			</div>
		</div>
	);
}

export function Atlas({ register }: View) {
	const rows = [
		[Channel, Private, Connect, Thread, Message],
		[Reaction, Canvas, List, Workflow, Huddle],
		[Pin, Schedule, Write, Later, Todo],
	];
	return (
		<div data-register={register} className={cn(s.root, s.stack)}>
			{rows.map((icons, i) => (
				<div key={i} className={b.atlas}>
					{icons.map((Icon, j) => (
						<Icon size={register === "compact" ? icon.meta : icon.feature} key={j} />
					))}
				</div>
			))}
		</div>
	);
}

export function Phone({ register }: View) {
	return (
		<div className={cn(s.root, b.phone)} data-register={register}>
			<div className={b.status}>
				<b>9:28</b>
				<SignalIcon size={icon.meta} aria-hidden />
				<WifiIcon size={icon.standard} aria-hidden />
				<BatteryFullIcon size={icon.tool} aria-hidden />
			</div>
			<div className={b.phoneHead}>
				<ChevronLeftIcon aria-hidden size={icon.back} />
				<Channel />
				<b>maps</b>
				<Huddle size={icon.heading} />
				<EllipsisIcon size={icon.heading} aria-hidden />
			</div>
			<div className={b.mobileFeed}>
				<div className={s.meta}>
					<span className={s.rule} />
					Today
					<span className={s.rule} />
				</div>
				<SlackMessage message={root} register={register} />
				<SlackMessage message={broadcast} register={register} />
				<SlackComposer register={register} draft={{ kind: "message", channel: "maps" }} />
			</div>
			<div className={b.homeIndicator} />
		</div>
	);
}

export function Workspace({ register }: View) {
	return (
		<div className={cn(s.root, b.desktop)} data-register={register}>
			<div className={b.search}>
				<SearchIcon aria-hidden size={icon.meta} />
				Search Riverline
			</div>
			<div className={b.columns}>
				<div className={b.iconBar}>
					<span>
						<HomeIcon size={icon.heading} aria-hidden />
						Home
					</span>
					<span>
						<Message size={icon.heading} />
						DMs
					</span>
					<span>
						<BellIcon size={icon.heading} aria-hidden />
						Activity
					</span>
					<span>
						<Todo size={icon.heading} />
						To-dos
					</span>
					<Photo person={iza} size={portrait.reply} />
				</div>
				<SideRail register={register} />
				<SlackConversation
					channel={maps}
					members={{ people: [iza, nori, teo], count: 14 }}
					tabs={["Files & links", "Bookmarks"]}
					register={register}
					entries={[
						{ kind: "day", id: "day", label: "Today" },
						{ kind: "message", id: "question", message: root },
						{ kind: "unread", id: "unread" },
						{ kind: "message", id: "answer", message: broadcast },
					]}
				>
					<SlackComposer draft={{ kind: "message", channel: "maps" }} register={register} />
				</SlackConversation>
			</div>
		</div>
	);
}
export function ThreadPanel({ register }: View) {
	return (
		<SlackThread thread={discussion} register={register}>
			<SlackComposer
				draft={{ kind: "reply", broadcast: false, channel: "maps" }}
				register={register}
			/>
		</SlackThread>
	);
}
export function Drafts({ register }: View) {
	return (
		<div className={cn(s.root, s.stack, s.paper, s.inset)} data-register={register}>
			<span className={s.heading}>Drafts &amp; sent</span>
			<div className={b.tabList}>
				<span>Drafts</span>
				<b>Scheduled</b>
				<span>Sent</span>
			</div>
			<SlackComposer
				register={register}
				draft={{ kind: "scheduled", channel: "maps", when: "tomorrow at 9:00 AM", text: original }}
			/>
			<SlackComposer
				register={register}
				draft={{
					kind: "scheduled",
					channel: "river-routes",
					when: "Monday at 10:30 AM",
					text: "Which stops need a new sign?",
				}}
			/>
		</div>
	);
}
export function EmojiPicker({ register }: View) {
	return (
		<div data-register={register} className={cn(s.root, s.paper, s.inset, s.stack, s.floating)}>
			<div className={s.row}>
				<SmileIcon size={icon.standard} aria-hidden />
				<span className={s.label}>Emoji</span>
				<SparklesIcon size={icon.inline} aria-hidden />
				<span>GIFs</span>
			</div>
			<div className={cn(s.meta, b.searchField)}>
				<SearchIcon size={icon.meta} aria-hidden />
				Search all emoji
			</div>
			<strong className={s.label}>Frequently Used</strong>
			<div className={b.emojiGrid}>
				{Object.values(emoji).map((item) => (
					<Emoji emoji={item} key={item.name} />
				))}
				{["😅", "🚀", "🎯", "🤔", "🙌", "💯", "😬", "🫠", "🌱", "🔥", "💡"].map((item) => (
					<span key={item}>{item}</span>
				))}
			</div>
			<div className={s.meta}>
				<Emoji emoji={emoji.tram} />
				:last_tram:
			</div>
		</div>
	);
}
export function EmojiBurst({ register }: View) {
	return (
		<div className={cn(s.root, b.burst)} data-register={register}>
			<span>✨</span>
			<span>🚀</span>
			<span>🙌</span>
			<span>❤️</span>
			<span>🎉</span>
			<span>👏</span>
			<span>🎯</span>
		</div>
	);
}
export function StatusMenu({ register }: View) {
	return (
		<div data-register={register} className={cn(s.root, s.stack, s.paper, s.inset, s.floating)}>
			<b className={s.heading}>Set a status</b>
			<div className={cn(s.row, b.searchField)}>🚋 Checking the river route</div>
			<div className={s.meta}>For Riverline</div>
			{[
				["🗓️ In a meeting", "1 hour"],
				["🚌 Commuting", "30 minutes"],
				["🤒 Out sick", "Today"],
				["🌴 Vacationing", "Until Monday"],
				["🏡 Working remotely", "Today"],
			].map(([label, until]) => (
				<div key={label} className={s.row}>
					<span className={s.grow}>{label}</span>
					<small>{until}</small>
				</div>
			))}
		</div>
	);
}
export function Writing({ register }: View) {
	return (
		<div data-register={register} className={cn(s.root, s.stack)}>
			<SlackComposer
				draft={{
					kind: "message",
					channel: "maps",
					text: [{ kind: "mention", text: "@Teo Bell" }, " Can you try the river route again?"],
				}}
				register={register}
			/>
			<span className={s.meta}>
				<span className={b.dots} aria-hidden>
					•••
				</span>
				<b>{teo.name}</b> is typing…
			</span>
		</div>
	);
}
export function Poll({ register }: View) {
	return (
		<SlackMessage
			register={register}
			message={{
				author: iza,
				state: "sent",
				time: "9:31 AM",
				text: [
					{ kind: "bold", text: "What should we test next?" },
					"\n👀  Switch routes while offline\n🚋  Add a stop before a reload\n👍  Reorder the stops",
				],
				reactions: [watching, { emoji: emoji.tram, count: 6 }, { emoji: emoji.plus, count: 4 }],
			}}
		/>
	);
}
export function Jump({ register }: View) {
	return (
		<div data-register={register} className={cn(s.root, s.row, b.jump)}>
			<ArrowDownIcon size={icon.inline} aria-hidden />3 new messages
		</div>
	);
}
export function Notification({ register }: View) {
	return (
		<div
			data-register={register}
			className={cn(s.root, s.row, b.notification, s.paper, s.inset, s.floating)}
		>
			<span>
				<Mark size={register === "native" ? icon.app : icon.feature} />
				<span className={b.counter}>1</span>
			</span>
			<div className={s.grow}>
				<div className={s.row}>
					<b className={s.grow}>#maps</b>
					<small>now</small>
				</div>
				<b>{nori.name}</b> mentioned you
			</div>
		</div>
	);
}

export function DirectMessage({ register }: View) {
	const mentor = { name: "Hephaestus", photo: mentorIcon, role: "App" } as const;
	return (
		<div
			data-register={register}
			className={cn(s.root, s.stack, register === "native" && [s.paper, s.inset])}
		>
			<div className={s.row}>
				<Photo person={mentor} size={portrait.collaborator} />
				<b>{mentor.name}</b>
				<span className={s.meta}>Direct message</span>
			</div>
			<Divider day="Today" />
			<SlackMessage
				register={register}
				message={{
					author: { ...iza, name: "You" },
					state: "edited",
					time: "9:08 AM",
					text: "How do I explain the steps without the recording?",
				}}
			/>
			<SlackMessage
				register={register}
				message={{
					author: mentor,
					state: "sent",
					time: "9:09 AM",
					text: [
						"Start with what you saw. For example, if you lost all four stops, you could write\n",
						{
							kind: "italic",
							text: "I saved four stops on the river route. After I reloaded the page, the list was empty.",
						},
						"\nWere you offline when you reloaded?",
					],
				}}
			/>
		</div>
	);
}

const channels = [
	{ slackChannelId: "maps", channelName: "maps", privateChannel: false },
	{ slackChannelId: "testing", channelName: "route-testing", privateChannel: true },
	{ slackChannelId: "pilot", channelName: "river-pilot", privateChannel: false, archived: true },
] satisfies (Parameters<typeof channelInfo>[0] & { slackChannelId: string })[];

export function ChannelPicker({ register }: View) {
	return (
		<div
			className={cn(s.root, s.stack, register === "native" && [s.paper, s.inset])}
			data-register={register}
		>
			<div className={s.meta}>Channels</div>
			{channels.map((channel) => (
				<SlackChannel
					key={channel.slackChannelId}
					register={register}
					channel={channelInfo(channel)}
				/>
			))}
		</div>
	);
}
