import { cn } from "cn";
import { branchStates, commentStates, devStates } from "@/integrations/figma/components/states";
import { State, type Surface } from "@/integrations/figma/examples/Design";
import { SymbolIcon, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import c from "./Collaboration.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Participant {
	name: string;
	color: "violet" | "blue" | "green" | "pink" | "orange";
}

export function Avatar({ person }: { person: Participant }) {
	return (
		<span aria-hidden className={cn(s.scheme, c.face, c.tint)} data-color={person.color}>
			{/^./u.exec(person.name)?.[0]}
		</span>
	);
}

export function Cursor({
	person,
	message,
	register = "native",
}: Surface & { person: Participant; message?: string }) {
	return (
		<span
			className={cn(s.root, c.cursor, c.tint)}
			data-color={person.color}
			data-chat={Boolean(message)}
			data-register={register}
		>
			<svg aria-hidden width="20" height="22" viewBox="0 0 20 22">
				<path
					d="M1 1 19 9 11 12 8 21Z"
					strokeWidth="1.5"
					strokeLinejoin="round"
					fill="currentColor"
				/>
			</svg>
			<span>
				{message !== undefined && (
					<span className={register === "native" ? "sr-only" : undefined}>{person.name} · </span>
				)}
				<bdi>{message ?? person.name}</bdi>
			</span>
		</span>
	);
}

export function CommentPin({
	person,
	read,
	register = "native",
}: Surface & { person: Participant; read: "read" | "unread" }) {
	return (
		<span className={cn(s.root, c.pin)} data-read={read} data-register={register}>
			<Avatar person={person} />
			<span className="sr-only">{person.name}</span>
			<span className={register === "native" ? "sr-only" : undefined}>
				{read === "unread" ? "Unread" : "Read"}
			</span>
		</span>
	);
}

export interface Comment {
	person: Participant;
	time: string;
	message: string;
	mention?: string;
	reactions?: readonly { emoji: string; count: number }[];
}
export interface Thread {
	state: "UNRESOLVED" | "RESOLVED";
	comment: Comment;
	replies?: readonly Comment[];
}

export function CommentText({ entry, register }: Surface & { entry: Comment }) {
	return (
		<div className={c.comment}>
			<Avatar person={entry.person} />
			<div>
				<div className={s.inline}>
					<strong>
						<bdi>{entry.person.name}</bdi>
					</strong>
					<span className={s.subtitle}>{entry.time}</span>
				</div>
				<div dir="auto">
					{entry.mention !== undefined && (
						<>
							<bdi className={c.mention}>@{entry.mention}</bdi>{" "}
						</>
					)}
					{entry.message}
				</div>
				{entry.reactions !== undefined && entry.reactions.length > 0 ? (
					<div className={c.reactions} data-register={register}>
						{entry.reactions.map(({ emoji, count }) => (
							<span key={emoji}>
								{emoji} {formatNumber(count)}
							</span>
						))}
					</div>
				) : null}
			</div>
		</div>
	);
}

export function CommentThread({ thread, register = "native" }: Surface & { thread: Thread }) {
	return (
		<div
			className={cn(s.root, c.thread, register === "native" && s.panel)}
			data-register={register}
		>
			<div className={c.bar}>
				<strong>Comment</strong>
				<State value={commentStates[thread.state]} register="compact" />
			</div>
			<CommentText entry={thread.comment} register={register} />
			{thread.replies?.map((entry) => (
				<CommentText key={`${entry.time}/${entry.person.name}`} entry={entry} register={register} />
			))}
		</div>
	);
}

const actions = {
	create: { icon: "branch", words: "created a branch" },
	request: { icon: "branch", words: "requested a review" },
	rerequest: { icon: "branch", words: "requested another review" },
	suggest: { icon: "comment", words: "suggested changes", state: branchStates.CHANGES_SUGGESTED },
	approve: { icon: "check", words: "approved the branch", state: branchStates.APPROVED },
	merge: { icon: "merge", words: "merged the branch", state: branchStates.MERGED },
	mention: { icon: "comment", words: "mentioned you in a comment" },
	resolve: { icon: "resolved", words: "resolved the comment", state: commentStates.RESOLVED },
	version: { icon: "version", words: "added a new version of the design" },
	publish: { icon: "publish", words: "published changes to the library" },
	ready: { icon: "code", words: "marked as ready for dev", state: devStates.READY_FOR_DEV },
	completed: { icon: "check", words: "marked as completed", state: devStates.COMPLETED },
	remove: { icon: "dash", words: "removed the status", state: devStates.NONE },
	vote: { icon: "stamp", words: "started a voting session" },
} satisfies Record<string, { icon: SymbolName; words: string; state?: typeof devStates.NONE }>;
export interface Activity {
	action: keyof typeof actions;
	actor: Participant;
	time: string;
	target: string;
	note?: string;
}

export function FigmaActivity({ activity, register = "native" }: Surface & { activity: Activity }) {
	const action = actions[activity.action];
	const ink = "state" in action ? action.state.ink : s.blue;
	return (
		<div className={cn(s.root, c.activity)} data-register={register}>
			<span className={c.avatar}>
				{register === "native" && <Avatar person={activity.actor} />}
				<span className={cn(c.eventIcon, ink)}>
					<SymbolIcon name={action.icon} size={register === "native" ? 12 : 15} />
				</span>
			</span>
			<div>
				<strong>
					<bdi>{activity.actor.name}</bdi>
				</strong>{" "}
				{action.words} <span className={cn(s.subtitle, c.when)}>{activity.time}</span>
				<div>
					<bdi>{activity.target}</bdi>
				</div>
				{activity.note !== undefined && (
					<div className={s.muted} dir="auto">
						{activity.note}
					</div>
				)}
			</div>
		</div>
	);
}

type Version = { time: string; author: Participant } & (
	| { kind: "autosave" }
	| { kind: "named"; name: string; description?: string }
	| { kind: "handoff"; status: "READY_FOR_DEV" | "COMPLETED"; description?: string }
);
function versionIcon(version: Version): SymbolName {
	if (version.kind === "handoff") {
		return version.status === "READY_FOR_DEV" ? "code" : "check";
	}
	return version.kind === "named" ? "version" : "clock";
}
function versionName(version: Version) {
	if (version.kind === "named") {
		return <bdi>{version.name}</bdi>;
	}
	return version.kind === "handoff" ? devStates[version.status].label : version.time;
}
export function VersionHistory({
	versions,
	register = "native",
}: Surface & { versions: readonly Version[] }) {
	return (
		<div
			className={cn(s.root, c.history, register === "native" && s.panel)}
			data-register={register}
		>
			<strong>Version history</strong>
			<ol>
				{versions.map((version) => (
					<li key={version.time}>
						<span className={c.checkpoint}>
							<SymbolIcon name={versionIcon(version)} size={13} />
						</span>
						<div>
							<strong>{versionName(version)}</strong>
							{version.kind !== "autosave" && version.description !== undefined && (
								<div className={s.muted} dir="auto">
									{version.description}
								</div>
							)}
							<div className={cn(s.inline, s.subtitle)}>
								<Avatar person={version.author} />
								<bdi>{version.author.name}</bdi>
								{version.kind !== "autosave" && <> · {version.time}</>}
							</div>
						</div>
					</li>
				))}
			</ol>
		</div>
	);
}
