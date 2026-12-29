import { cn } from "cn";
import { Stamp } from "@/integrations/figma/components/Stamp";
import {
	ivy,
	jamFile,
	lea,
	notes,
	ren,
	results,
	sol,
	voting,
} from "@/integrations/figma/foundations/fixtures";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { BoardTools, ZoomControls } from "@/integrations/figma/items/board/BoardTools";
import { Cursor, Avatar } from "@/integrations/figma/items/board/Collaboration";
import { DecisionFlow } from "@/integrations/figma/items/board/DecisionFlow";
import {
	JamCanvas,
	JamSection,
	StickyNote,
	VotingSession,
} from "@/integrations/figma/items/board/FigJam";
import { FileCard, type Surface } from "./Design";
import w from "./participants.module.css";
import p from "./Workshop.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function Participants({ register = "native" }: Surface) {
	return (
		<span className={cn(s.root, w.people)} data-register={register}>
			{[lea, sol, ren, ivy].map((person) => (
				<span key={person.name}>
					<Avatar person={person} />
					<span className="sr-only">{person.name}</span>
				</span>
			))}
			<span>+4</span>
		</span>
	);
}

export function JamTile({ register = "native" }: Surface) {
	return (
		<FileCard register={register} file={jamFile}>
			<JamCanvas>
				<div className={w.tile}>
					{notes.map((note) => (
						<StickyNote key={note.paper} note={{ paper: note.paper, text: note.text }} />
					))}
				</div>
			</JamCanvas>
		</FileCard>
	);
}

export function Workshop({ register = "native" }: Surface) {
	return (
		<JamCanvas>
			<div className={w.workshop} data-register={register}>
				<div className={w.top}>
					<span className={cn(s.root, p.file)}>
						<SymbolIcon name="jam" />
						<strong>{jamFile.name}</strong>
					</span>
					<div className={p.participants}>
						<Participants register={register} />
						{register === "native" && <strong className={p.share}>Share</strong>}
					</div>
				</div>
				<JamSection register={register} name="What happens on the trail?">
					<div className={w.cluster}>
						{notes.map((note) => (
							<StickyNote note={note} key={note.paper} register={register} />
						))}
					</div>
				</JamSection>
				<div className={w.chat}>
					<Cursor person={ren} message="I’d use this" register={register} />
					<Cursor person={ivy} register={register} />
				</div>
				{register === "native" && (
					<>
						<BoardTools active="pointer" />
						<ZoomControls />
					</>
				)}
			</div>
		</JamCanvas>
	);
}

export function VoteBoard({
	register = "native",
	phase,
}: Surface & { phase: "voting" | "results" }) {
	return (
		<JamCanvas>
			<div className={cn(s.root, s.center)}>
				<VotingSession session={phase === "results" ? results : voting} register={register} />
				{phase === "results" && (
					<Cursor person={ren} message="I’ll test this one" register={register} />
				)}
				{register === "native" && phase === "results" && <BoardTools active="pointer" />}
			</div>
		</JamCanvas>
	);
}

export function StampWheel({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, w.wheel)} data-register={register}>
			{(["up", "plus", "star", "question", "down"] as const).map((kind) => (
				<Stamp key={kind} kind={kind} size={register === "native" ? 32 : 22} />
			))}
			<span className={w.dot} role="img" aria-label="Green dot" />
			<Avatar person={lea} />
			<Stamp kind="heart" size={register === "native" ? 32 : 22} />
			{register === "native" && (
				<div className={w.emotes}>
					<span>😍</span>
					<span>😱</span>
					<span>🔥</span>
					<span>🙏</span>
					<SymbolIcon name="plus" />
				</div>
			)}
		</div>
	);
}

export function Sketch({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, w.sketch)} data-register={register}>
			<div className={w.tape} aria-hidden />
			<strong>Try this one</strong>
			<svg
				aria-hidden
				viewBox="0 0 270 114"
				fill="none"
				strokeLinecap="round"
				strokeLinejoin="round"
			>
				<path d="M37 73Q83 68 159 70" strokeWidth="17" opacity=".45" />
				<path
					d="M92 25C46 25 14 29 10 54S25 97 91 96s94-20 92-41-34-37-84-31l-26 5"
					strokeWidth="4.3"
				/>
				<path d="M172 99q64 1 77-75m-21 17 21-19 10 28" strokeWidth="4" />
			</svg>
		</div>
	);
}

export function Journey({ register = "native" }: Surface) {
	return (
		<JamCanvas>
			<JamSection register={register} name="Before losing signal">
				<DecisionFlow
					register={register}
					start={{ shape: "pill", label: "At home", color: "blue" }}
					decision="Space?"
					exits={[
						{ when: "Yes", target: { shape: "rectangle", label: "Save map", color: "green" } },
						{ when: "No", target: { shape: "rectangle", label: "Clear space", color: "pink" } },
					]}
				/>
			</JamSection>
		</JamCanvas>
	);
}

export function TableNotes({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, w.table)} data-register={register}>
			<table>
				<caption>Trail interviews</caption>
				<thead>
					<tr>
						<th scope="col">Place</th>
						<th scope="col">Prepare</th>
						<th scope="col">Check</th>
					</tr>
				</thead>
				<tbody>
					<tr>
						<th scope="row">Home</th>
						<td>
							<StickyNote register={register} note={{ text: "Check storage", paper: "yellow" }} />
						</td>
						<td>File size</td>
					</tr>
					<tr>
						<th scope="row">Trail</th>
						<td>Open map</td>
						<td>
							<StickyNote register={register} note={{ text: "No signal", paper: "blue" }} />
						</td>
					</tr>
				</tbody>
			</table>
		</div>
	);
}
