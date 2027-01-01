import { cn } from "cn";
import { MicOffIcon, MonitorUpIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { huddleState } from "@/integrations/slack/components/library-states";
import { Huddle, Sound } from "@/integrations/slack/foundations/glyphs";
import { icon, portrait } from "@/integrations/slack/foundations/metrics";
import { SlackReplies, type Replies } from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import h from "./huddle.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

interface Member {
	person: Person;
	mic: "muted" | "speaking" | "on";
	sharing?: true | { src: string; alt: string };
}
export type HuddleInfo = { channel: string; duration: string; topic?: string; thread?: Replies } & (
	| { state: "live"; members: readonly Member[] }
	| { state: "ended"; attended: readonly Person[]; endedAt: string }
);
export function SlackHuddle({
	huddle,
	register = "native",
}: {
	huddle: HuddleInfo;
	register?: Register;
}) {
	const { state, channel, topic, duration, thread } = huddle;
	const def = huddleState[state];
	const live = state === "live";
	const compact = register === "compact";
	return (
		<div
			className={cn(s.root, s.stack, !compact && [s.paper, s.inset], h.huddle)}
			data-register={register}
			data-live={live}
		>
			<div className={s.row}>
				<span className={cn(s.line, def.ink)}>
					<def.icon size={icon.heading} />
					<b>{def.label}</b>
				</span>
				<span className={s.meta}>
					{live ? "" : `at ${huddle.endedAt} · `}
					{duration}
				</span>
			</div>
			<div className={s.row}>
				<b>#{channel}</b>
				{topic !== undefined && <span>{topic}</span>}
			</div>
			{live ? (
				<div className={h.tiles}>
					{!compact &&
						huddle.members.map(
							({ person, sharing }) =>
								typeof sharing === "object" && (
									<div key={person.name} className={h.member}>
										<img
											src={sharing.src}
											alt={sharing.alt}
											className={h.share}
											referrerPolicy="no-referrer"
										/>
										<div className={h.memberName}>
											<MonitorUpIcon size={icon.meta} aria-hidden /> {person.name}’s screen
										</div>
									</div>
								),
						)}
					{huddle.members.map(({ person, mic, sharing }, index) => (
						<div key={index} className={h.member} data-mic={mic}>
							<Photo person={person} size={compact ? portrait.chip : portrait.huddle} />
							<div className={h.memberName}>
								{mic === "speaking" && <Sound size={icon.meta} />}
								{mic === "muted" && <MicOffIcon size={icon.caret} aria-hidden />}
								<bdi>{person.name}</bdi>
								{mic !== "on" && <span className="sr-only">{mic}</span>}
							</div>
							{sharing !== undefined && (
								<span className={h.sharing}>
									<MonitorUpIcon size={icon.caret} aria-hidden />
									Sharing
									{compact && typeof sharing === "object" && (
										<span className="sr-only">{sharing.alt}</span>
									)}
								</span>
							)}
						</div>
					))}
				</div>
			) : (
				<div className={s.row}>
					<span className={s.cluster}>
						{huddle.attended.map((person, index) => (
							<Photo key={index} person={person} size={portrait.collaborator} />
						))}
					</span>
					<span className={s.meta}>{huddle.attended.map((person) => person.name).join(", ")}</span>
				</div>
			)}
			{thread && <SlackReplies replies={thread} register={register} />}
		</div>
	);
}
export function HuddleInvitation({
	from,
	channel,
	register = "native",
}: {
	from: Person;
	channel: string;
	register?: Register;
}) {
	return (
		<div data-register={register} className={cn(s.root, s.row, h.invite)}>
			<Huddle size={icon.feature} />
			<Photo person={from} size={register === "native" ? portrait.invite : portrait.chip} />
			<span className={s.grow}>
				<b>{from.name}</b> invited you to a huddle in <b>#{channel}</b>
			</span>
		</div>
	);
}
