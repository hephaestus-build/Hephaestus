import { cn } from "cn";
import type { Availability, Board, Piece } from "@/domain/integrations/contract/define-integration";
import { AlignmentGrid } from "@/integrations/figma/components/AlignmentGrid";
import { Choice } from "@/integrations/figma/components/Choice";
import { ColorChip } from "@/integrations/figma/components/ColorChip";
import { Counter } from "@/integrations/figma/components/Counter";
import { Direction } from "@/integrations/figma/components/Direction";
import { Fork } from "@/integrations/figma/components/Fork";
import { Mark } from "@/integrations/figma/components/Mark";
import { SelectionBounds } from "@/integrations/figma/components/SelectionBounds";
import { Stamp } from "@/integrations/figma/components/Stamp";
import {
	branchStates,
	commentStates,
	devStates,
	fileStates,
	voteStates,
	type Handoff,
} from "@/integrations/figma/components/states";
import { StickyPalette } from "@/integrations/figma/components/StickyPalette";
import { Tally } from "@/integrations/figma/components/Tally";
import { Timestamp } from "@/integrations/figma/components/Timestamp";
import { ValueField } from "@/integrations/figma/components/ValueField";
import { VariableValue } from "@/integrations/figma/components/VariableValue";
import { VoteStamp } from "@/integrations/figma/components/VoteStamp";
import { VoteWheel } from "@/integrations/figma/components/VoteWheel";
import { AutoLayout } from "@/integrations/figma/examples/AutoLayout";
import { ConflictList } from "@/integrations/figma/examples/ConflictList";
import {
	BranchReview,
	DevStatus,
	FigmaPath,
	State,
	LayerRow,
	type Layer,
} from "@/integrations/figma/examples/Design";
import { LayerPanel } from "@/integrations/figma/examples/DesignCanvas";
import { FileBrowser } from "@/integrations/figma/examples/FileBrowser";
import { FolderRow } from "@/integrations/figma/examples/FolderRow";
import { InspectInstance } from "@/integrations/figma/examples/InspectInstance";
import { ReviewRequest } from "@/integrations/figma/examples/ReviewRequest";
import {
	BranchComparison,
	Editor,
	FrameDetail,
	HandoffFeed,
	ProjectHistory,
	Prototype,
	TrailTile,
	Variants,
	Versions,
} from "@/integrations/figma/examples/trail";
import { VariableCollection } from "@/integrations/figma/examples/VariableCollection";
import {
	JamTile,
	Journey,
	Participants,
	VoteBoard,
	Sketch,
	StampWheel,
	TableNotes,
	Workshop,
} from "@/integrations/figma/examples/workshop";
import { adapter } from "@/integrations/figma/integration";
import { BoardTools, ZoomControls } from "@/integrations/figma/items/board/BoardTools";
import { CaptureNote } from "@/integrations/figma/items/board/CaptureNote";
import {
	CommentPin,
	CommentThread,
	Cursor,
	Avatar,
	FigmaActivity,
} from "@/integrations/figma/items/board/Collaboration";
import {
	Connector,
	JamSection,
	Shape,
	StickyNote,
	VotingSession,
	type Sticky,
} from "@/integrations/figma/items/board/FigJam";
import { NoteTools } from "@/integrations/figma/items/board/NoteTools";
import {
	BoardExcerpt,
	CapturedElement,
	CapturedSection,
	NativePreview,
} from "@/integrations/figma/items/board/Preview";
import { StickySelection } from "@/integrations/figma/items/board/StickySelection";
import {
	activities,
	pages,
	variables,
	autoLayout,
	renewed,
	reviewRequest,
	changes,
	approved,
	capturedAt,
	branch,
	discussion,
	fileName,
	frameName,
	framePreview,
	ivy,
	jamFile,
	layers,
	lea,
	notes,
	prompt,
	ren,
	results,
	selection,
	voting,
	snapshot,
	sol,
} from "./fixtures";
import {
	Bezier,
	Excerpt,
	MixedList,
	Notification,
	Phone,
	Sharing,
	Unknown,
	Wordmark,
} from "./gallery";
import { SymbolIcon } from "./glyphs";
import { source } from "./sources";
import g from "./gallery.module.css";
import s from "./tokens.module.css";

const example = { status: "example" } satisfies Availability;
function needed(field: string): Availability {
	return { status: "needed", field };
}
function available(field: string): Availability {
	return { status: "available", field };
}

function piece(
	id: `FG-${number}`,
	section: Piece["section"],
	label: string,
	link: string,
	availability: Availability,
	render: Piece["render"],
	options?: Pick<Piece, "note" | "compare" | "wide">,
): Piece {
	return { id, section, label, source: link, availability, render, ...options };
}

const additions = [
	piece(
		"FG-135",
		"kinds",
		"Sticky note tools",
		source.sticky,
		example,
		() => <NoteTools note={notes[0]} />,
		{ wide: true },
	),
	piece("FG-136", "kinds", "Selection", source.sticky, example, (r) => (
		<SelectionBounds>
			<StickyNote register={r} note={notes[1]} />
		</SelectionBounds>
	)),
	piece(
		"FG-137",
		"kinds",
		"FigJam toolbar",
		source.jam,
		example,
		() => <BoardTools active="pointer" />,
		{ wide: true },
	),
	piece("FG-138", "kinds", "Zoom", source.jam, example, () => <ZoomControls />),
	piece("FG-139", "kinds", "Vote stamp", source.vote, example, () => <VoteStamp kind="star" />),
	piece(
		"FG-140",
		"kinds",
		"Votes left",
		source.vote,
		example,
		() => <VoteWheel remaining={1} voter={lea} />,
		{ wide: true },
	),
	piece("FG-141", "kinds", "Vote total", source.vote, example, () => <Tally count={7} />),
	piece("FG-142", "kinds", "Decision", source.connector, example, () => (
		<div className={s.fork}>
			<Fork labels={["Yes", "No"]} />
		</div>
	)),
	piece("FG-143", "kinds", "Alignment", source.flows, example, () => (
		<AlignmentGrid position="top left" />
	)),
	piece("FG-144", "kinds", "Flow", source.flows, example, () => <Direction flow="horizontal" />),
	piece("FG-145", "kinds", "Hug contents", source.ui3, example, () => (
		<ValueField label="Width" prefix="W" value="Hug" menu />
	)),
	piece("FG-146", "kinds", "Alias", source.collections, example, () => (
		<VariableValue value={{ type: "alias", name: "Forest / 900" }} />
	)),
	piece("FG-147", "kinds", "Missing variable", source.collections, example, () => (
		<ValueField label="Corner radius" state="missing" value="Radius / Medium" />
	)),
	piece(
		"FG-148",
		"kinds",
		"Mode",
		source.modes,
		example,
		(r) => <VariableCollection register={r} title="Trail maps" variables={variables} />,
		{ wide: true },
	),
	piece("FG-149", "references", "Inherited access", source.folders, example, () => (
		<FolderRow
			folder={{
				name: "Map symbols",
				parent: "Navigation",
				access: "inherited",
				count: 4,
				color: "green",
			}}
		/>
	)),
	piece("FG-150", "references", "Restricted folder", source.folders, example, () => (
		<FolderRow folder={{ name: "Research", access: "limited", count: 2, color: "violet" }} />
	)),
	piece("FG-151", "activities", "Review time", source.request, example, () => (
		<Timestamp at={reviewRequest.requestedAt} />
	)),
	piece("FG-152", "kinds", "Ready for dev count", source.ready, example, () => (
		<Counter value={12} />
	)),
	piece("FG-153", "kinds", "Use branch", source.update, example, () => <Choice choice="Branch" />),
	piece("FG-154", "evidence", "Resolve conflicts", source.update, example, () => (
		<ConflictList
			conflicts={[
				{ layer: { kind: "vector", name: "Ridge line" }, choice: "Main" },
				{ layer: { kind: "text", name: "Route name" } },
			]}
		/>
	)),
	piece(
		"FG-155",
		"compositions",
		"Selected sticky note",
		source.sticky,
		example,
		(r) =>
			r === "native" ? (
				<StickySelection note={notes[1]} palette />
			) : (
				<StickyNote note={notes[1]} register={r} />
			),
		{ wide: true },
	),
	piece(
		"FG-156",
		"compositions",
		"File browser",
		source.folders,
		example,
		(r) => <FileBrowser register={r} />,
		{ wide: true },
	),
	piece(
		"FG-157",
		"compositions",
		"Inspect instance",
		source.inspect,
		example,
		(r) => <InspectInstance register={r} />,
		{ wide: true },
	),
	piece("FG-158", "kinds", "Stamp", source.stamp, example, (r) => (
		<Stamp kind="heart" size={r === "native" ? 36 : 20} />
	)),
	piece("FG-159", "people", "Profile photo", source.share, example, () => (
		<span className={cn(s.root, s.inline)}>
			<Avatar person={ivy} />
			{ivy.name}
		</span>
	)),
	piece(
		"FG-160",
		"kinds",
		"Duplicate to drafts",
		source.trash,
		example,
		(r) => (
			<span className={cn(s.root, s.inline, r === "native" && s.panel)}>
				<SymbolIcon name="duplicate" />
				Duplicate to drafts
			</span>
		),
		{
			note: "A copy in Drafts does not restore the original comments, versions or library connections.",
		},
	),
] satisfies Piece[];

const brand = [
	piece("FG-01", "brand", "Figma icon", source.brand, example, (r) => (
		<Mark size={r === "native" ? 64 : 24} />
	)),
	piece("FG-02", "brand", "Figma wordmark", source.brand, example, (r) => (
		<Wordmark register={r} />
	)),
	piece("FG-03", "brand", "Figma Design", source.editor, example, (r) => (
		<span className={cn(s.root, s.inline)}>
			<SymbolIcon name="design" size={r === "native" ? 28 : 16} />
			Figma Design
		</span>
	)),
	piece("FG-04", "brand", "FigJam", source.jam, example, (r) => (
		<span className={cn(s.root, s.inline)}>
			<SymbolIcon name="jam" size={r === "native" ? 28 : 16} />
			FigJam
		</span>
	)),
	piece("FG-05", "brand", "Figma icon sizes", source.brand, example, (r) => (
		<span className={cn(s.root, s.inline)}>
			{[12, 16, 20, 24, 32].map((size) => (
				<span className={s.stack} key={size}>
					<Mark size={size} />
					{r === "native" && size}
				</span>
			))}
		</span>
	)),
	piece(
		"FG-06",
		"brand",
		"Layers",
		source.theme,
		example,
		(r) => (
			<div className={cn(s.root, g.type, r === "native" && s.panel)}>
				<b>Aa</b>
				<div>
					Inter<div className={s.subtitle}>Regular · Medium</div>
				</div>
			</div>
		),
		{ note: "The preview uses the system font when Inter isn’t installed." },
	),
	piece(
		"FG-07",
		"brand",
		"Sticky note colors",
		source.colors,
		example,
		() => <StickyPalette selected="yellow" />,
		{ wide: true, note: "The FigJam capture excludes colors." },
	),
] satisfies Piece[];

const layersByKind = [
	["FG-11", "Page", "page", "Routes", source.editor],
	["FG-12", "Section", "section", "Offline", source.section],
	["FG-13", "Frame", "frame", frameName, source.frame],
	["FG-14", "Main component", "component", "Save map", source.component],
	["FG-15", "Instance", "instance", "Save map", source.component],
	["FG-16", "Component set", "set", "Download", source.variants],
	["FG-17", "Variant", "variant", "State=Saved", source.variants],
	["FG-18", "Auto layout", "layout", "Route details", source.layout],
	["FG-19", "Text", "text", "8.2 km · 3 h 20 min", source.layer],
	["FG-20", "Vector", "vector", "Ridge line", source.vector],
	["FG-21", "Variable", "variable", "Surface / Forest", source.variables],
] as const satisfies readonly [Piece["id"], string, Layer["kind"], string, string][];

const stickies = [
	["FG-25", notes[0]],
	["FG-26", notes[1]],
	["FG-27", notes[2]],
	["FG-28", notes[3]],
	[
		"FG-29",
		{ text: "Check storage before the hike", paper: "blue", shape: "rectangle", author: sol.name },
	],
	[
		"FG-30",
		{
			text: "What if we let people save the whole route at home and open it even when the signal drops?",
			paper: "orange",
			shape: "rectangle",
			author: ivy.name,
		},
	],
	["FG-31", { text: "Print directions", paper: "white" }],
	["FG-32", { text: "Where does the trail start?", paper: "teal", stamps: ["up"] }],
	["FG-33", { text: "The last bus leaves at four", paper: "red", author: ren.name }],
	["FG-34", { text: "Ask a ranger", paper: "gray", author: lea.name }],
] as const satisfies readonly [Piece["id"], Sticky][];

const kinds = [
	piece(
		"FG-08",
		"kinds",
		"Figma Design file",
		source.editor,
		needed("File name, thumbnail, edit time and branches"),
		(r) => <TrailTile register={r} />,
	),
	piece(
		"FG-09",
		"kinds",
		"FigJam file",
		source.jam,
		needed("File name, thumbnail and edit time"),
		(r) => <JamTile register={r} />,
	),
	piece(
		"FG-10",
		"kinds",
		"Branch",
		source.branch,
		needed("Branch, main file and change count"),
		(r) => <BranchReview register={r} branch={{ ...branch, state: "ACTIVE" }} />,
	),
	...layersByKind.map(([id, label, kind, name, link]) =>
		piece(
			id,
			"kinds",
			label,
			link,
			needed(kind === "variable" ? "Variable collection and name" : "Design node type and name"),
			(r) => <LayerRow register={r} layer={{ kind, name }} />,
		),
	),
	piece(
		"FG-22",
		"kinds",
		"Version history",
		source.version,
		needed("File versions, authors and handoff history"),
		(r) => <Versions register={r} />,
	),
	piece(
		"FG-23",
		"kinds",
		"Comment",
		source.comment,
		needed("Comment text, author, replies and reactions"),
		(r) => <CommentThread register={r} thread={discussion} />,
	),
	piece("FG-24", "kinds", "FigJam section", source.workshop, example, (r) => (
		<JamSection register={r} name="Trail interviews">
			<StickyNote register={r} note={notes[0]} />
		</JamSection>
	)),
	...stickies.map(([id, note]) =>
		piece(
			id,
			"kinds",
			"Sticky note",
			source.sticky,
			example,
			(r) => <StickyNote note={note} register={r} />,
			{ note: "The host reads the note’s text. It omits color, stamps, and author." },
		),
	),
	piece("FG-35", "kinds", "Shape with text", source.shape, example, (r) => (
		<Shape register={r} node={{ shape: "diamond", label: "Space?", color: "yellow" }} />
	)),
	piece("FG-36", "kinds", "Straight connector", source.connector, example, (r) => (
		<Connector register={r} connection={{ route: "straight", label: "Save" }} />
	)),
	piece("FG-37", "kinds", "Bent connector", source.connector, example, (r) => (
		<Connector register={r} connection={{ route: "bent", label: "Try again" }} />
	)),
	piece("FG-38", "kinds", "Curved connector", source.connector, example, (r) => (
		<Connector register={r} connection={{ route: "curved", label: "Later", line: "dashed" }} />
	)),
	piece("FG-39", "kinds", "Stamp wheel", source.stamp, example, (r) => <StampWheel register={r} />),
	piece("FG-40", "kinds", "Stamps", source.stamp, example, (r) => (
		<span className={cn(s.root, s.inline)}>
			{(["up", "heart", "plus", "star", "question", "down"] as const).map((kind) => (
				<Stamp kind={kind} key={kind} size={r === "native" ? 30 : 20} />
			))}
		</span>
	)),
	piece("FG-41", "kinds", "Timer, music, voting", source.timer, example, (r) => (
		<span className={cn(s.root, g.timer)} data-register={r}>
			05:00
		</span>
	)),
	piece("FG-42", "kinds", "Washi tape and marker", source.drawing, example, (r) => (
		<Sketch register={r} />
	)),
	piece("FG-43", "kinds", "Table", source.table, example, (r) => <TableNotes register={r} />),
	piece("FG-44", "kinds", "Vector edit mode", source.vector, example, (r) => (
		<Bezier register={r} />
	)),
	piece(
		"FG-45",
		"kinds",
		"Prototype",
		source.prototype,
		example,
		(r) => <Prototype register={r} />,
		{ wide: true },
	),
] satisfies Piece[];

const files = [
	["FG-46", "DRAFTS"],
	["FG-47", "FOLDER"],
	["FG-48", "TRASH"],
	["FG-49", "DELETED"],
] as const;
const branches = [
	["FG-50", "ACTIVE", source.branch],
	["FG-51", "IN_REVIEW", source.request],
	["FG-52", "CHANGES_SUGGESTED", source.review],
	["FG-161", "IN_REVIEW", source.request],
	["FG-53", "APPROVED", source.review],
	["FG-54", "CONFLICTS", source.update],
	["FG-55", "MERGED", source.branch],
	["FG-56", "ARCHIVED", source.branch],
] as const;
const handoffs = [
	["FG-57", { status: "NONE" }],
	["FG-58", { status: "READY_FOR_DEV" }],
	["FG-59", { status: "READY_FOR_DEV", changed: true }],
	["FG-60", { status: "COMPLETED" }],
	["FG-61", { status: "COMPLETED", changed: true }],
] as const satisfies readonly [Piece["id"], Handoff][];
const lifecycle = [
	...files.map(([id, state]) =>
		piece(
			id,
			"lifecycle",
			fileStates[state].label,
			state === "DRAFTS" || state === "FOLDER" ? source.folders : source.trash,
			needed("File location and deletion status"),
			(r) => <State register={r} value={fileStates[state]} />,
		),
	),
	...branches.map(([id, state, link]) =>
		piece(
			id,
			"lifecycle",
			branchStates[state].label,
			link,
			needed("Branch status, review request, reviewer and response"),
			(r) => {
				const info = { ...branch, state };
				if (state === "IN_REVIEW") {
					return (
						<ReviewRequest
							branch={info}
							request={id === "FG-161" ? renewed : reviewRequest}
							register={r}
						/>
					);
				}
				if (state === "CHANGES_SUGGESTED") {
					return <ReviewRequest branch={info} request={changes} register={r} />;
				}
				if (state === "APPROVED") {
					return <ReviewRequest branch={info} request={approved} register={r} />;
				}
				return <BranchReview branch={info} register={r} />;
			},
			{ compare: id === "FG-51" ? "waiting" : undefined },
		),
	),
	...handoffs.map(([id, handoff]) => {
		const edited = "changed" in handoff;
		return piece(
			id,
			"lifecycle",
			devStates[handoff.status].label + (edited ? " · Changed" : ""),
			source.dev,
			needed(
				edited
					? "Layer status and a separate change signal"
					: "Layer devStatus or DEV_MODE_STATUS_UPDATE.status",
			),
			(r) => <DevStatus handoff={handoff} register={r} />,
			{
				compare: handoff.status === "COMPLETED" && !edited ? "done" : undefined,
				note: edited
					? "Figma adds Changed after an edit. The status field alone doesn’t report it."
					: undefined,
			},
		);
	}),
	piece(
		"FG-62",
		"lifecycle",
		commentStates.UNRESOLVED.label,
		source.comment,
		needed("Comment.resolved_at"),
		(r) => <State register={r} value={commentStates.UNRESOLVED} />,
	),
	piece(
		"FG-63",
		"lifecycle",
		commentStates.RESOLVED.label,
		source.comment,
		needed("Comment.resolved_at"),
		(r) => <State register={r} value={commentStates.RESOLVED} />,
	),
	piece("FG-64", "lifecycle", commentStates.DELETED.label, source.comment, example, (r) => (
		<State register={r} value={commentStates.DELETED} />
	)),
	piece("FG-65", "lifecycle", voteStates.setup.label, source.vote, example, (r) => (
		<VotingSession register={r} session={{ ...prompt, phase: "setup" }} />
	)),
	piece(
		"FG-66",
		"lifecycle",
		voteStates.voting.label,
		source.vote,
		example,
		(r) => <VotingSession register={r} session={voting} />,
		{ wide: true, note: "During the vote, only your own stamps are visible." },
	),
	piece(
		"FG-67",
		"lifecycle",
		voteStates.results.label,
		source.vote,
		example,
		(r) => <VotingSession register={r} session={results} />,
		{ wide: true },
	),
] satisfies Piece[];

const eventSources = {
	create: ["FG-68", "Create branch", source.branch],
	request: ["FG-69", "Request review", source.request],
	rerequest: ["FG-162", "Request another review", source.request],
	mention: ["FG-70", "Mention", source.comments],
	suggest: ["FG-71", "Suggest changes", source.review],
	resolve: ["FG-72", "Resolve", source.comment],
	approve: ["FG-73", "Approve", source.review],
	merge: ["FG-74", "Merge branch", source.branch],
	publish: ["FG-75", "Publish changes", source.library],
	ready: ["FG-76", "Ready for dev", source.ready],
	version: ["FG-77", "New version", source.ready],
	completed: ["FG-78", "Completed", source.ready],
} as const satisfies Record<(typeof activities)[number]["action"], [Piece["id"], string, string]>;

const activityPieces = [
	...activities.map((activity) => {
		const [id, label, link] = eventSources[activity.action];
		return piece(
			id,
			"activities",
			label,
			link,
			needed(`${label} event, actor, time and target`),
			(r) => <FigmaActivity activity={activity} register={r} />,
			{ compare: activity.action === "mention" ? "comment" : undefined },
		);
	}),
	piece(
		"FG-79",
		"activities",
		"Remove status",
		source.webhook,
		needed("DEV_MODE_STATUS_UPDATE.status = NONE"),
		(r) => (
			<FigmaActivity
				register={r}
				activity={{ action: "remove", actor: lea, time: "3 hours ago", target: frameName }}
			/>
		),
	),
	piece("FG-80", "activities", "Start voting", source.vote, example, (r) => (
		<FigmaActivity
			register={r}
			activity={{ action: "vote", actor: ivy, time: "Yesterday", target: prompt.prompt }}
		/>
	)),
	piece("FG-81", "activities", "Notification", source.mobile, example, (r) => (
		<Notification register={r} />
	)),
] satisfies Piece[];

const people = [
	piece(
		"FG-82",
		"people",
		"People with access",
		source.permissions,
		needed("File permissions and display names"),
		(r) => <Sharing register={r} />,
		{ compare: "people" },
	),
	piece("FG-83", "people", "Team", source.team, needed("Team name and membership"), (r) => (
		<FigmaPath
			register={r}
			parts={[
				{ icon: "team", name: "Field studies" },
				{ icon: "folder", name: "Field guides" },
				{ icon: "folder", name: "Navigation" },
			]}
		/>
	)),
	piece("FG-84", "people", "Seats", source.seats, example, (r) => (
		<div className={cn(s.root, s.stack, r === "native" && s.panel)}>
			{["Full", "Dev", "Collab", "View"].map((seat) => (
				<span className={s.inline} key={seat}>
					<SymbolIcon name="team" size={14} />
					{seat}
				</span>
			))}
		</div>
	)),
	piece("FG-85", "people", "Open session", source.guests, example, (r) => (
		<div className={cn(s.root, s.inline, r === "native" && s.panel)}>
			<Avatar person={ivy} />
			{ivy.name}
			<span className={s.subtitle}>Visitor</span>
		</div>
	)),
	piece("FG-86", "people", "Multiplayer", source.jam, example, (r) => (
		<Participants register={r} />
	)),
	piece("FG-87", "people", "Cursor", source.chat, example, (r) => (
		<Cursor register={r} person={lea} />
	)),
	piece("FG-88", "people", "Cursor chat", source.chat, example, (r) => (
		<Cursor register={r} person={sol} message="Which route?" />
	)),
	piece("FG-89", "people", "High-five", source.stamp, example, (r) => (
		<span role="img" aria-label="High-five" className={g.highFive} data-register={r}>
			🖐️<span>✦</span>🤚
		</span>
	)),
	piece("FG-90", "people", "Spotlight me", source.spotlight, example, (r) => (
		<span className={cn(s.root, r === "native" ? g.spotlight : s.inline)}>
			<SymbolIcon name="spotlight" />
			Spotlight me
		</span>
	)),
	piece("FG-91", "people", "Follow", source.spotlight, example, (r) => (
		<div className={cn(s.root, r === "native" ? g.follow : s.inline)}>
			<strong>Following {lea.name}</strong>
			<Cursor register={r} person={lea} />
		</div>
	)),
	piece("FG-92", "people", "Mention", source.comment, needed("Comment text and mentions"), (r) => (
		<span className={cn(s.root, s.inline, s.blue, r === "native" && s.panel)}>
			<Avatar person={lea} />@{lea.name}
		</span>
	)),
	piece("FG-93", "people", "Plugin", source.plugin, example, (r) => (
		<span className={cn(s.root, s.inline, r === "native" && s.panel)}>
			<SymbolIcon name="shape" />
			Trail contrast <span className={s.subtitle}>Plugin</span>
		</span>
	)),
] satisfies Piece[];

const references = [
	piece("FG-94", "references", "File", source.folders, needed("Folder path and file name"), (r) => (
		<FigmaPath
			register={r}
			parts={[
				{ icon: "folder", name: "Navigation" },
				{ icon: "design", name: fileName },
			]}
		/>
	)),
	piece(
		"FG-95",
		"references",
		"Link to selection",
		source.share,
		needed("Page, section and frame names"),
		(r) => (
			<FigmaPath
				register={r}
				parts={[
					{ icon: "page", name: "Routes" },
					{ icon: "section", name: "Offline" },
					{ icon: "frame", name: frameName },
				]}
			/>
		),
	),
	piece(
		"FG-96",
		"references",
		"Link to branch",
		source.branch,
		needed("File and branch names"),
		(r) => (
			<FigmaPath
				register={r}
				parts={[
					{ icon: "design", name: fileName },
					{ icon: "branch", name: branch.name },
				]}
			/>
		),
	),
	piece(
		"FG-97",
		"references",
		"Link to version",
		source.version,
		needed("File version label and link"),
		(r) => (
			<FigmaPath
				register={r}
				parts={[
					{ icon: "design", name: fileName },
					{ icon: "version", name: "First field test" },
				]}
			/>
		),
	),
	piece(
		"FG-98",
		"references",
		"FigJam board",
		source.jam,
		available("HostCapturePreview.title"),
		(r) => <FigmaPath register={r} parts={[{ icon: "jam", name: jamFile.name }]} />,
		{ note: "The title identifies the capture. It may differ from the file name." },
	),
	piece(
		"FG-99",
		"references",
		"Frames with the same name",
		source.share,
		needed("Page and frame names"),
		(r) => (
			<div className={cn(s.root, s.stack)}>
				{["Routes", "Archive"].map((name) => (
					<FigmaPath
						key={name}
						register={r}
						parts={[
							{ icon: "page", name },
							{ icon: "frame", name: frameName },
						]}
					/>
				))}
			</div>
		),
	),
	piece("FG-100", "references", "Frame name", source.frame, example, (r) => (
		<div dir="rtl">
			<FigmaPath
				register={r}
				parts={[
					{ icon: "page", name: "الخرائط" },
					{ icon: "frame", name: "خريطة الطريق بلا اتصال · 8 MB" },
				]}
			/>
		</div>
	)),
	piece("FG-101", "references", "Long file name", source.files, example, (r) => (
		<FigmaPath
			register={r}
			parts={[
				{
					icon: "design",
					name: "Regional trail maps for all four seasons and the return trip through the western foothills",
				},
			]}
		/>
	)),
	piece(
		"FG-102",
		"references",
		"File unavailable",
		source.linkError,
		example,
		(r) => (
			<span className={cn(s.root, s.inline, r === "native" && s.panel)}>
				<SymbolIcon name="lock" />
				File unavailable
			</span>
		),
		{ note: "A missing file and a file you can’t open can look the same." },
	),
	piece("FG-103", "references", "Unknown status", source.webhook, example, (r) => (
		<Unknown register={r} />
	)),
] satisfies Piece[];

const elementSources = new Map<string, [`FG-${number}`, string, string]>([
	["figma.section", ["FG-104", "Section", source.workshop]],
	["figma.sticky", ["FG-105", "Sticky note", source.sticky]],
	["figma.shape", ["FG-106", "Shape", source.shape]],
	["figma.connector", ["FG-107", "Connector", source.connector]],
	["figma.text", ["FG-108", "Text", source.tools]],
	["figma.table", ["FG-109", "Table", source.table]],
	["figma.cell", ["FG-110", "Cell", source.table]],
]);

const evidence = [
	...selection.map((element) => {
		const record = elementSources.get(element.kind);
		if (!record) {
			throw new Error(`Missing source for ${element.kind}`);
		}
		const [id, label, link] = record;
		return piece(
			id,
			"evidence",
			label,
			link,
			available(`HostCapturePreview.elements[] · HostCaptureElement.kind = ${element.kind}, text`),
			(r) => <CapturedElement register={r} element={element} />,
			{ note: "The capture preserves the words. It omits color, position, and author." },
		);
	}),
	piece(
		"FG-111",
		"evidence",
		"Connector outside the selection",
		source.connector,
		available("HostCaptureElement.text · figma.connector"),
		(r) => (
			<BoardExcerpt
				register={r}
				kind="figma.connector"
				text="Connector “Next” from “Open map” to nothing in the selection"
			/>
		),
		{ note: "The excerpt can’t tell you if the other end is unattached." },
	),
	piece(
		"FG-112",
		"evidence",
		"Read comment",
		source.comment,
		needed("Comment author and read status"),
		(r) => <CommentPin register={r} person={ren} read="read" />,
	),
	piece(
		"FG-113",
		"evidence",
		"Unread comment",
		source.comment,
		needed("Comment author and read status"),
		(r) => <CommentPin register={r} person={sol} read="unread" />,
	),
	piece(
		"FG-114",
		"evidence",
		"Resolved comment",
		source.comment,
		needed("Thread, reactions and resolved_at"),
		(r) => <CommentThread register={r} thread={{ ...discussion, state: "RESOLVED" }} />,
	),
	piece(
		"FG-115",
		"evidence",
		"Layers",
		source.editor,
		needed("Design layer tree and visibility"),
		(r) => <LayerPanel pages={pages} register={r} layers={layers} />,
	),
	piece("FG-116", "evidence", "Component variants", source.variants, example, (r) => (
		<Variants register={r} />
	)),
	piece(
		"FG-117",
		"evidence",
		"Auto layout",
		source.layout,
		needed("Frame direction, gap and padding"),
		(r) => <AutoLayout layout={autoLayout} register={r} />,
	),
	piece("FG-118", "evidence", "Fill", source.inspect, example, () => <ColorChip color="forest" />),
	piece("FG-119", "evidence", "Annotation", source.annotation, example, (r) => (
		<div className={cn(s.root, r === "native" && g.annotation)}>
			<strong>Save map</strong>
			<div>Keep the size visible when the label wraps.</div>
		</div>
	)),
	piece(
		"FG-120",
		"evidence",
		"Measurements",
		source.annotation,
		example,
		(r) => <FrameDetail register={r} />,
		{ wide: true },
	),
	piece(
		"FG-121",
		"evidence",
		"Resolve conflicts",
		source.update,
		example,
		(r) => <BranchComparison register={r} />,
		{ wide: true },
	),
	piece(
		"FG-122",
		"evidence",
		"Voting results",
		source.vote,
		example,
		(r) => <VoteBoard phase="results" register={r} />,
		{ wide: true, note: "The plugin doesn’t capture votes or stamps." },
	),
] satisfies Piece[];

const compositions = [
	piece(
		"FG-123",
		"compositions",
		"FigJam workshop",
		source.workshop,
		example,
		(r) => <Workshop register={r} />,
		{ wide: true },
	),
	piece(
		"FG-124",
		"compositions",
		"Flowchart",
		source.connector,
		example,
		(r) => <Journey register={r} />,
		{ wide: true },
	),
	piece(
		"FG-125",
		"compositions",
		"Figma Design editor",
		source.editor,
		example,
		(r) => <Editor register={r} />,
		{ wide: true },
	),
	piece(
		"FG-126",
		"compositions",
		"Ready for dev view",
		source.ready,
		example,
		(r) => <HandoffFeed register={r} />,
		{ wide: true },
	),
	piece(
		"FG-127",
		"compositions",
		"Activity",
		source.version,
		example,
		(r) => <ProjectHistory register={r} />,
		{ wide: true, note: "The timeline follows the change from branch creation through handoff." },
	),
	piece(
		"FG-128",
		"compositions",
		"Board preview",
		source.jam,
		available("HostCapturePreview.title"),
		(r) => (
			<div className={cn(s.root, r === "native" && s.panel)}>
				<NativePreview {...snapshot} />
			</div>
		),
	),
	piece(
		"FG-129",
		"compositions",
		"Board excerpt",
		source.jam,
		example,
		(r) => <Excerpt register={r} />,
		{
			wide: true,
			note: "The frame identifies the excerpt. The illustrated notes include authors, colors and stamps that the capture omits.",
		},
	),
	piece(
		"FG-130",
		"compositions",
		"Files and comments",
		source.files,
		example,
		(r) => <MixedList register={r} />,
		{ wide: true },
	),
	piece(
		"FG-131",
		"compositions",
		"Figma mobile app",
		source.mobile,
		example,
		(r) => <Phone register={r} />,
		{ wide: true },
	),
	piece(
		"FG-132",
		"compositions",
		"Section contents",
		source.workshop,
		example,
		(r) => (
			<div className={cn(s.root, s.stack)}>
				<CapturedSection register={r} elements={selection} sectionId="8:1" />
				<CaptureNote
					at={capturedAt}
					omissions="This example shows direct children only. It omits table cells, original spacing, stamps and authors."
				/>
			</div>
		),
		{
			wide: true,
			note: "The elements follow HostCapturePreview.elements. The capture time is illustrative.",
		},
	),
	piece(
		"FG-133",
		"compositions",
		"Cast votes",
		source.vote,
		example,
		(r) => <VoteBoard phase="voting" register={r} />,
		{
			wide: true,
			note: "FigJam hides other people’s votes and cursors until the session ends.",
		},
	),
	piece(
		"FG-134",
		"compositions",
		"Frame preview",
		source.ready,
		needed("Frame, containing file, Dev Mode status and developer"),
		(r) => (
			<div className={cn(s.root, r === "native" && s.panel)}>
				<NativePreview {...framePreview} />
			</div>
		),
	),
] satisfies Piece[];

export const board = {
	adapter,
	prefix: "FG",
	summary:
		"The team turns a FigJam vote into an offline map. Follow the branch, the review, and the handoff of the Copper Pass frame.",
	pieces: [
		...brand,
		...kinds,
		...lifecycle,
		...activityPieces,
		...people,
		...references,
		...evidence,
		...compositions,
		...additions,
	],
	flows: [
		{
			label: "Files and Trash",
			transitions: [
				{ from: "FG-46", to: "FG-47", cause: "Lea moves a draft into the folder." },
				{ from: "FG-47", to: "FG-48", cause: "Lea moves the file to Trash." },
				{ from: "FG-48", to: "FG-47", cause: "Lea restores the file to the original folder." },
				{
					from: "FG-48",
					to: "FG-46",
					cause:
						"The original folder is gone. Lea chooses Duplicate to drafts. The copy loses comments, version history, permissions and library connections.",
				},
				{ from: "FG-48", to: "FG-49", cause: "The owner permanently deletes the file." },
			],
		},
		{
			label: "Branch review",
			transitions: [
				{ from: "FG-50", to: "FG-51", cause: "Lea asks Ren to review the branch." },
				{ from: "FG-51", to: "FG-52", cause: "Ren suggests a change to the download label." },
				{
					from: "FG-52",
					to: "FG-161",
					cause: "Lea adds the file size and requests another review.",
				},
				{ from: "FG-161", to: "FG-53", cause: "Ren approves the branch." },
				{ from: "FG-53", to: "FG-55", cause: "Lea merges the changes into the main file." },
				{ from: "FG-50", to: "FG-54", cause: "Sol edits the same layer in the main file." },
				{
					from: "FG-54",
					to: "FG-50",
					cause: "Lea picks a version for each conflict and updates the branch.",
				},
				{ from: "FG-50", to: "FG-56", cause: "Lea archives a branch without merging it." },
				{ from: "FG-56", to: "FG-50", cause: "Lea restores the unmerged branch." },
			],
		},
		{
			label: "Dev Mode",
			transitions: [
				{ from: "FG-57", to: "FG-58", cause: "Lea marks the frame as ready for dev." },
				{ from: "FG-58", to: "FG-59", cause: "Lea edits the label. Figma flags the change." },
				{ from: "FG-59", to: "FG-58", cause: "Lea adds a note and selects Done with changes." },
				{ from: "FG-58", to: "FG-60", cause: "Sol marks the frame as completed." },
				{ from: "FG-60", to: "FG-61", cause: "Lea revises the completed frame." },
				{
					from: "FG-61",
					to: "FG-58",
					cause: "Lea finishes the changes and hands the frame back to Sol.",
				},
				{ from: "FG-58", to: "FG-57", cause: "Lea removes the status." },
			],
		},
		{
			label: "Comment thread",
			transitions: [
				{ from: "FG-62", to: "FG-63", cause: "Lea resolves the comment after the edit." },
				{ from: "FG-63", to: "FG-62", cause: "Ren clears the check mark to reopen the thread." },
				{ from: "FG-62", to: "FG-64", cause: "Ren deletes the original comment and its replies." },
			],
		},
		{
			label: "Voting session",
			transitions: [
				{
					from: "FG-65",
					to: "FG-66",
					cause: "Ivy starts the vote. Each person gets three stamps.",
				},
				{
					from: "FG-66",
					to: "FG-67",
					cause: "Ivy ends voting for everyone. FigJam reveals the results.",
				},
			],
		},
	],
} satisfies Board;
