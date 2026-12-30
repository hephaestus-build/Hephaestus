import { cn } from "cn";
import { Fragment, type ReactNode } from "react";
import { Stamp, type StampKind } from "@/integrations/figma/components/Stamp";
import { voteStates } from "@/integrations/figma/components/states";
import { Tally } from "@/integrations/figma/components/Tally";
import { VoteStamp } from "@/integrations/figma/components/VoteStamp";
import { VoteWheel } from "@/integrations/figma/components/VoteWheel";
import { State, type Surface } from "@/integrations/figma/examples/Design";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import { Cursor, type Participant } from "./Collaboration";
import j from "./FigJam.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export type Paper =
	| "white"
	| "gray"
	| "green"
	| "teal"
	| "blue"
	| "violet"
	| "pink"
	| "red"
	| "orange"
	| "yellow";
export interface Sticky {
	text: string;
	paper: Paper;
	author?: string;
	bold?: boolean;
	strike?: boolean;
	shape?: "square" | "rectangle";
	stamps?: readonly StampKind[];
}

export function StickyNote({
	fill,
	note,
	register = "native",
	votes,
}: Surface & {
	fill?: string;
	note: Omit<Sticky, "paper"> & { paper?: Paper };
	votes?: readonly StampKind[];
}) {
	return (
		<div
			className={cn(s.root, j.paper, j.sticky)}
			style={fill === undefined ? undefined : { "--sticky-fill": fill }}
			data-bold={note.bold}
			data-strike={note.strike}
			data-register={register}
			data-paper={note.paper}
			data-shape={note.shape}
		>
			{register === "compact" && <SymbolIcon name="sticky" size={15} />}
			<bdi>{note.text}</bdi>
			{votes && votes.length > 0 && (
				<div className={j.voted} data-scatter={register === "native" && votes.length <= 7}>
					{votes.map((kind, index) => (
						<VoteStamp
							key={`${index}-${kind}`}
							kind={kind}
							size={register === "native" ? 32 : 19}
						/>
					))}
				</div>
			)}
			{(note.author !== undefined || (note.stamps?.length ?? 0) > 0) && (
				<div className={j.footer}>
					{note.author !== undefined && <bdi className={j.signature}>{note.author}</bdi>}
					{note.stamps !== undefined && note.stamps.length > 0 ? (
						<span className={j.stamped}>
							{note.stamps.map((stamp, index) => (
								<Stamp
									key={`${stamp}-${index}`}
									kind={stamp}
									size={register === "native" ? 32 : 19}
								/>
							))}
						</span>
					) : null}
				</div>
			)}
		</div>
	);
}

export function JamSection({
	name,
	register = "native",
	children,
}: Surface & { name?: string; children?: ReactNode }) {
	return (
		<div className={cn(s.root, j.section)} data-register={register}>
			{name !== undefined && (
				<div className={j.tab}>
					<SymbolIcon name="section" size={14} />
					<bdi>{name}</bdi>
				</div>
			)}
			{children !== undefined && <div className={j.sectionBody}>{children}</div>}
		</div>
	);
}

export function JamCanvas({
	children,
	zoom,
}: {
	children: ReactNode;
	zoom?: "overview" | "detail";
}) {
	return (
		<div className={cn(s.root, j.canvas)} data-zoom={zoom}>
			{children}
		</div>
	);
}

export interface DiagramNode {
	shape: "pill" | "diamond" | "rectangle" | "ellipse";
	label: string;
	color: "blue" | "pink" | "green" | "violet" | "yellow" | "teal";
}
export function Shape({ node, register = "native" }: Surface & { node: DiagramNode }) {
	return (
		<span
			className={cn(s.root, j.shape)}
			data-register={register}
			data-shape={node.shape}
			data-color={node.color}
		>
			{register === "compact" && (
				<SymbolIcon name={node.shape === "diamond" ? "instance" : "shape"} size={14} />
			)}
			<bdi>{node.label}</bdi>
		</span>
	);
}

export interface Connection {
	route: "straight" | "bent" | "curved";
	label?: string;
	line?: "dashed" | "solid";
}
const routes = {
	straight: "M1 18H93",
	bent: "M1 3h7q8 0 8 8q0 7 8 7h48q8 0 8 8q0 7 7 7h6",
	curved: "M1 3C60 3 36 33 93 33",
};
export function Connector({
	connection,
	register = "native",
}: Surface & { connection: Connection }) {
	const { route, label, line } = connection;
	const y = route === "straight" ? 18 : 33;
	return (
		<span className={cn(s.root, j.connector)} data-register={register}>
			{label !== undefined && <bdi>{label}</bdi>}
			<svg
				viewBox="0 0 96 36"
				role="img"
				aria-label={`${line === "dashed" ? "Dashed " : ""}${route} connector`}
				fill="none"
				stroke="currentColor"
				strokeLinecap="round"
				strokeLinejoin="round"
			>
				<path d={routes[route]} strokeDasharray={line === "dashed" ? "5 5" : undefined} />
				<path d={`M87 ${y - 5}l6 5-6 5`} />
			</svg>
		</span>
	);
}

interface Ballot {
	prompt: string;
	limit: number;
}
export type Vote = Ballot &
	(
		| { phase: "setup" }
		| {
				phase: "voting";
				voter?: Participant;
				options: readonly { note: Sticky; mine: readonly StampKind[] }[];
		  }
		| {
				phase: "results";
				options: readonly { note: Sticky; votes: number; stamps?: readonly StampKind[] }[];
		  }
	);

export function VotingSession({ session, register = "native" }: Surface & { session: Vote }) {
	const { phase, prompt, limit } = session;
	const used =
		session.phase === "voting"
			? session.options.reduce((total, row) => total + row.mine.length, 0)
			: 0;
	return (
		<div className={cn(s.root, j.vote)} data-register={register}>
			<div className={cn(s.root, j.voteHeading, register === "native" && s.panel)}>
				<State register="compact" value={voteStates[phase]} />
				<strong>{prompt}</strong>
				{phase === "voting" ? (
					<span>
						{formatNumber(used)} of {formatNumber(limit)} {limit === 1 ? "vote" : "votes"} used
					</span>
				) : (
					<span className={s.subtitle}>
						{formatNumber(limit)} {limit === 1 ? "vote" : "votes"} per person
					</span>
				)}
			</div>
			{session.phase !== "setup" && (
				<ol className={j.ballot} aria-label="Voting options">
					{session.options.map((option, i) => {
						const stamps = "mine" in option ? option.mine : option.stamps;
						return (
							<li key={`${i}-${option.note.text}`}>
								<StickyNote note={option.note} register={register} votes={stamps} />
								{"votes" in option && <Tally count={option.votes} />}
							</li>
						);
					})}
				</ol>
			)}
			{phase === "voting" && register === "native" && (
				<VoteWheel remaining={Math.max(0, limit - used)} voter={session.voter} />
			)}
		</div>
	);
}

/** A sequence in reading order. An absent connection leaves the notes separate. */
export interface FigJamExcerpt {
	section?: string;
	notes: readonly (Sticky & { fromPrevious?: Connection })[];
	vote?: Vote;
	cursors?: readonly { person: Participant; message?: string }[];
}

declare module "@/integrations/items/ladder" {
	interface EvidenceFacts {
		board?: FigJamExcerpt;
	}
}

export function FigJamBoard({ board, register = "native" }: Surface & { board: FigJamExcerpt }) {
	const { section, notes, vote, cursors } = board;
	const content = (
		<>
			<div className={j.strip} data-count={notes.length} data-register={register}>
				{notes.map((note, index) => (
					<Fragment key={`${index}/${note.text}`}>
						{index > 0 && note.fromPrevious && (
							<Connector connection={note.fromPrevious} register={register} />
						)}
						<StickyNote register={register} note={note} />
					</Fragment>
				))}
			</div>
			{vote?.phase !== "voting" &&
				cursors?.map(({ person, message }) => (
					<div className={j.review} key={person.name}>
						<Cursor register={register} person={person} message={message} />
					</div>
				))}
		</>
	);
	return (
		<JamCanvas>
			<div className={j.board} data-vote={vote !== undefined}>
				{section === undefined ? (
					<div>{content}</div>
				) : (
					<JamSection name={section} register={register}>
						{content}
					</JamSection>
				)}
				{vote && <VotingSession register={register} session={vote} />}
			</div>
		</JamCanvas>
	);
}
