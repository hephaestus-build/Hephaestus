import { cn } from "cn";
import { ArchiveRestoreIcon, BellIcon, CheckIcon, CircleIcon, UserPlusIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { type EmojiInfo, Emoji } from "@/integrations/slack/components/Emoji";
import { CheckMark } from "@/integrations/slack/components/Option";
import { channelState } from "@/integrations/slack/components/states";
import {
	Canvas,
	MentionIcon,
	Huddle,
	Later,
	Pin,
	Reaction,
	Thread,
	Todo,
} from "@/integrations/slack/foundations/glyphs";
import { portrait, icon } from "@/integrations/slack/foundations/metrics";
import { type Body, RichText } from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { ActivityViews } from "./ActivityViews";
import a from "./activity.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

const events = {
	mention: { label: "Mention", verb: "Mention in", icon: MentionIcon },
	reply: { label: "Thread", verb: "Thread in", icon: Thread },
	react: { label: "Reaction", verb: "Reacted", icon: Reaction },
	pin: { label: "Pin", verb: "Pinned a message in", icon: Pin },
	huddle: { label: "Huddle", verb: "Huddle in", icon: Huddle },
	canvas: { label: "Canvas", verb: "Comment on", icon: Canvas },
	joined: { label: "Channel", verb: "Joined", icon: UserPlusIcon },
	archived: { label: "Channel", verb: "Archived", icon: channelState.archived.icon },
	restored: { label: "Channel", verb: "Unarchived", icon: ArchiveRestoreIcon },
};
export type Activity = {
	actor: Person;
	unread?: boolean;
	selected?: boolean;
	time: string;
	place: string;
	excerpt?: Body;
} & ({ kind: "react"; emoji: EmojiInfo } | { kind: Exclude<keyof typeof events, "react"> });
function Destination({ event }: { event: Activity }) {
	return (
		<>
			{events[event.kind].verb}{" "}
			{event.kind === "react" && (
				<>
					<Emoji emoji={event.emoji} /> to your message in{" "}
				</>
			)}
			<bdi>{event.place}</bdi>
		</>
	);
}

export function SlackActivity({
	event,
	dense = false,
	register = "native",
}: {
	event: Activity;
	dense?: boolean;
	register?: Register;
}) {
	const { actor, time, excerpt } = event;
	const def = events[event.kind];
	const compact = register === "compact";
	if (dense) {
		const selected = event.selected === true;
		return (
			<div className={cn(s.root, a.dense)} data-register={register}>
				<div className={a.item} data-unread={event.unread} data-selected={selected}>
					<CheckMark checked={selected} />
					<span className={a.face}>
						<Photo person={actor} size={compact ? portrait.reply : portrait.dense} />
					</span>
					<bdi className={a.actor}>
						<span className="sr-only">
							{selected ? "Selected" : "Not selected"}
							{event.unread === true && ", unread"}.{" "}
						</span>
						{actor.name}
					</bdi>
					<div className={a.summary}>
						<span className={a.where}>
							<Destination event={event} />
						</span>
						{excerpt !== undefined && (
							<>
								{" "}
								<RichText text={excerpt} />
							</>
						)}
					</div>
					<small>{time}</small>
				</div>
			</div>
		);
	}
	return (
		<div className={cn(s.root, a.activity)} data-register={register} data-unread={event.unread}>
			<span className={a.photo}>
				<Photo person={actor} size={compact ? portrait.dense : portrait.activity} />
				<span className={actor.photo === undefined ? undefined : a.over}>
					<def.icon size={compact ? icon.caret : icon.heading} aria-hidden />
				</span>
			</span>
			<div className={s.grow}>
				<div className={s.row}>
					{event.unread === true && <span className="sr-only">Unread</span>}
					<bdi className={cn(a.actor, s.grow)}>{actor.name}</bdi>
					<small>{time}</small>
				</div>
				<div className={a.where}>
					<Destination event={event} />
				</div>
				{excerpt !== undefined && (
					<div className={a.excerpt}>
						<RichText text={excerpt} />
					</div>
				)}
			</div>
		</div>
	);
}

export function ActivityFeed({
	items,
	dense = false,
	register = "native",
}: {
	items: readonly Activity[];
	dense?: boolean;
	register?: Register;
}) {
	return (
		<div className={cn(s.root, s.surface, a.feed)} data-register={register}>
			<ActivityViews
				unread={items.filter((event) => event.unread === true).length}
				dense={dense}
				selection={{
					count: items.filter((event) => event.selected === true).length,
					total: items.length,
				}}
			/>
			{items.length > 0 ? (
				<div className={a.items} data-dense={dense}>
					{items.map((event) => (
						<SlackActivity
							key={event.time + event.kind + event.actor.name}
							event={event}
							dense={dense}
							register={register}
						/>
					))}
				</div>
			) : (
				<div className={a.empty}>
					<span aria-hidden>🎉</span>
					<b>You’re all caught up</b>
				</div>
			)}
		</div>
	);
}
export type PersonalItem = { text: string; channel: string } & (
	| { kind: "Saved" }
	| { kind: "In progress" | "Completed"; reminder?: string }
);
export function SlackTodo({
	item,
	register = "native",
}: {
	item: PersonalItem;
	register?: Register;
}) {
	const Icon = item.kind === "Saved" ? Later : Todo;
	return (
		<div
			data-register={register}
			className={cn(s.root, s.stack, register === "native" && [s.paper, s.inset])}
		>
			<div className={s.meta}>
				<Icon />
				{item.kind}
				<span className={s.grow} />#{item.channel}
			</div>
			<div className={s.row}>
				{item.kind === "Completed" ? (
					<>
						<CheckIcon size={icon.standard} aria-hidden className={s.green} />
						<s>{item.text}</s>
					</>
				) : (
					<>
						{item.kind === "In progress" && <CircleIcon size={icon.inline} aria-hidden />}
						{item.text}
					</>
				)}
			</div>
			{item.kind !== "Saved" && item.reminder !== undefined && (
				<span className={s.meta}>
					<BellIcon size={icon.meta} aria-hidden />
					{item.reminder}
				</span>
			)}
		</div>
	);
}
