import { cn } from "cn";
import { Mark } from "@/integrations/figma/components/Mark";
import {
	BranchReview,
	DevStatus,
	LayerRow,
	type Surface,
} from "@/integrations/figma/examples/Design";
import { CopperPass, SaveMap, TrailTile } from "@/integrations/figma/examples/trail";
import { JamTile } from "@/integrations/figma/examples/workshop";
import { CaptureNote } from "@/integrations/figma/items/board/CaptureNote";
import {
	CommentPin,
	CommentText,
	CommentThread,
	Avatar,
} from "@/integrations/figma/items/board/Collaboration";
import { BoardExcerpt, NativePreview } from "@/integrations/figma/items/board/Preview";
import { Citation } from "@/integrations/items/ItemPreview";
import {
	boardExample,
	branch,
	discussion,
	fileName,
	frameName,
	lea,
	ren,
	snapshot,
	sol,
} from "./fixtures";
import { SymbolIcon } from "./glyphs";
import black from "./wordmark-black.svg";
import white from "./wordmark-white.svg";
import g from "./gallery.module.css";
import s from "./tokens.module.css";

export function Wordmark({ register = "native" }: Surface) {
	return (
		<span className={cn(s.root, g.wordmark)} data-register={register}>
			<img src={black} alt="Figma" />
			<img src={white} alt="Figma" />
		</span>
	);
}

export function Bezier({ register = "native" }: Surface) {
	return (
		<svg
			className={cn(s.root, g.bezier)}
			data-register={register}
			viewBox="0 0 220 90"
			role="img"
			aria-label="Vector path with two anchor points and Bézier handles"
			fill="none"
			strokeWidth="1.5"
		>
			<path d="M12 77Q93 5 206 57" stroke="currentColor" strokeWidth="3" />
			<path d="M12 77 93 5 206 57" />
			<g>
				<path d="M9 74h6v6H9zM203 54h6v6h-6z" />
				<circle cx="93" cy="5" r="3.5" />
			</g>
		</svg>
	);
}

export function Sharing({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, g.people, register === "native" && s.panel)}>
			<strong>People with access</strong>
			{(
				[
					[lea, "Owner"],
					[ren, "Can edit"],
					[sol, "Can view"],
				] as const
			).map(([person, role]) => (
				<div className={s.inline} key={role}>
					<Avatar person={person} />
					<strong>{person.name}</strong>
					<span className={cn(s.trailing, s.muted)}>{role}</span>
				</div>
			))}
		</div>
	);
}

export function Notification({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, s.inline, register === "native" && s.panel)}>
			<Mark size={register === "native" ? 32 : 18} />
			<div>
				<strong>{fileName}</strong> <span className={s.subtitle}>2 min ago</span>
				<div>{ren.name} mentioned you in a comment</div>
			</div>
		</div>
	);
}

export function Phone({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, g.phone)} data-register={register}>
			<div className={g.mobileHeader}>
				<strong>{fileName}</strong>
			</div>
			<div className={g.context}>
				<div>
					<CopperPass />
					<SaveMap variant="plain" />
				</div>
				<span>
					<CommentPin person={discussion.comment.person} read="unread" />
				</span>
			</div>
			<div>
				<CommentText entry={discussion.comment} register={register} />
				{discussion.replies.map((entry) => (
					<CommentText key={entry.person.name} entry={entry} register={register} />
				))}
			</div>
			<div className={cn(s.inline, s.muted, g.replies)}>
				<SymbolIcon name="reply" />1 reply
			</div>
		</div>
	);
}

export function MixedList({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, g.mixed)} data-register={register}>
			<TrailTile register={register} />
			<JamTile register={register} />
			<BranchReview branch={{ ...branch, state: "IN_REVIEW" }} register={register} />
			<div className={cn(s.root, s.stack, register === "native" && s.panel)}>
				<LayerRow layer={{ name: frameName, kind: "frame" }} register={register} />
				<DevStatus handoff={{ status: "READY_FOR_DEV", changed: true }} register={register} />
			</div>
			<CommentThread thread={discussion} register={register} />
		</div>
	);
}

export function Unknown({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, register === "native" && s.panel)}>
			<NativePreview
				to={{ ...snapshot.to, state: { code: "NEW_STATE", name: "Status unknown" } }}
			/>
		</div>
	);
}

export function Excerpt({ register = "native" }: Surface) {
	const { location, text, board } = boardExample.facts.evidence;
	return (
		<div className={cn(s.root, g.evidence)}>
			{register === "native" ? (
				<Citation {...boardExample} />
			) : (
				<>
					<NativePreview {...boardExample} />
					<BoardExcerpt
						kind={boardExample.to.kind}
						board={board}
						location={location}
						text={text}
						register={register}
					/>
				</>
			)}
			<CaptureNote
				at={register === "compact" ? boardExample.facts.at : undefined}
				omissions="Only two notes are shown. The colors, authors and stamps are illustrative. The capture omits them."
			/>
		</div>
	);
}
