import { cn } from "cn";
import { use, type ReactElement } from "react";
import type { FigJamBoard, FigJamBounds, FigJamNoteNode, FigJamTableNode } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { FindingTarget } from "@/domain/evidence/FindingTarget";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";
import { ItemPartLink } from "@/domain/items/ArrivalTarget";
import {
	type BoardGroup,
	boardGroups,
	everyGroup,
	notesOf,
} from "@/integrations/figma/items/board/board-groups";
import { JamCanvas, JamSection, StickyNote } from "@/integrations/figma/items/board/FigJam";
import { BoardEntry } from "@/integrations/figma/items/board/Preview";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import b from "./WorkContent.module.css";
import styles from "@/integrations/figma/foundations/tokens.module.css";

export function WorkContent({ board, level }: { board: FigJamBoard; level: 2 | 3 }) {
	const groups = boardGroups(board);
	if (groups.length === 0) {
		return <p className={cn(styles.root, styles.muted)}>This submission has no words.</p>;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className={cn(styles.root, "grid min-w-0 gap-3")}>
			<Heading className="sr-only">Board</Heading>
			<JamCanvas>
				<div className="grid min-w-0 gap-4">
					{groups.map((group) => (
						<Group key={group.section?.id ?? "loose"} group={group} />
					))}
				</div>
			</JamCanvas>
		</section>
	);
}

function titleOf({ section }: BoardGroup) {
	return firstNonBlank(section?.name);
}

function Group({ group }: { group: BoardGroup }) {
	const { section, notes, tables, connectors, sections } = group;
	const title = titleOf(group);
	return (
		<div className="grid min-w-0 gap-2">
			<JamSection name={title}>
				{notes.length + tables.length + connectors.length + sections.length > 0 && (
					<div className="grid min-w-0 grid-cols-1 gap-4">
						{notes.length > 0 && (
							<SectionNotes notes={notes} title={title} bounds={section?.bounds} />
						)}
						{tables.map(({ table, notes: onTable }) => (
							<BoardTable key={table.id} table={table} notes={onTable} />
						))}
						{connectors.length > 0 && (
							<ul aria-label="Connectors" className="grid gap-1">
								{connectors.map(({ connector, from, to }) => (
									<li key={connector.id}>
										<BoardEntry
											kind="connector"
											text={`${from} → ${to}${hasText(connector.text.trim()) ? `: ${connector.text}` : ""}`}
										/>
									</li>
								))}
							</ul>
						)}
						{sections.map((inside) => (
							<Group key={inside.section?.id} group={inside} />
						))}
					</div>
				)}
			</JamSection>
			<FindingTarget section={targetOf(group)} />
		</div>
	);
}

/** What a review can cite in one section, by the ids of the submission. */
function targetOf(group: BoardGroup, onlyId?: string) {
	const elements = [
		...notesOf(group).map(({ id, form, text }) => ({ id, text, kind: form })),
		...group.tables.flatMap(({ table }) =>
			table.cells.map(({ id, text }) => ({ id, text, kind: "cell" })),
		),
		...group.connectors.map(({ connector: { id, text } }) => ({ id, text, kind: "connector" })),
	];
	return {
		id: group.section?.id,
		title: titleOf(group),
		elements: onlyId === undefined ? elements : elements.filter(({ id }) => id === onlyId),
	};
}

/** One section, or one sticky note of it, for a link to that part alone. */
export function BoardPart({
	group,
	sticky,
	review,
}: {
	group: BoardGroup;
	sticky?: FigJamNoteNode;
	review?: ReactElement;
}) {
	const title = titleOf(group);
	return (
		<div data-agent-hidden className={styles.root}>
			<JamCanvas>
				{sticky ? (
					<>
						<JamSection name={title}>
							<Loose notes={[sticky]} title={title} />
						</JamSection>
						<FindingTarget section={targetOf(group, sticky.id)} />
					</>
				) : (
					<Group group={group} />
				)}
			</JamCanvas>
			{review && <div hidden>{review}</div>}
		</div>
	);
}

/** FigJam does not say where a table lies, so it follows the notes of its section. */
function BoardTable({ table, notes }: { table: FigJamTableNode; notes: FigJamNoteNode[] }) {
	const cells = new Map(table.cells.map((cell) => [`${cell.row}:${cell.column}`, cell]));
	return (
		<div
			role="group"
			aria-label="Table"
			// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- A scrollable region has to be keyboard-reachable; axe's `scrollable-region-focusable` fails without it.
			tabIndex={0}
			className={b.scroller}
		>
			<table className={b.table}>
				<tbody>
					{Array.from({ length: table.rows }, (_row, row) => (
						<tr key={row}>
							{Array.from({ length: table.columns }, (_column, column) => {
								const cell = cells.get(`${row}:${column}`);
								const heads =
									(row === 0 && table.headerRow) || (column === 0 && table.headerColumn);
								const Cell = heads ? "th" : "td";
								return (
									<Cell key={column} scope={heads ? scopeOf(row, table) : undefined}>
										{cell ? (
											<bdi>{cell.text}</bdi>
										) : (
											<span className={styles.subtitle}>Not sent</span>
										)}
										{notes
											.filter(({ cellId }) => cellId === cell?.id)
											.map((note) => (
												<BoardNote key={note.id} note={note} />
											))}
									</Cell>
								);
							})}
						</tr>
					))}
				</tbody>
			</table>
		</div>
	);
}

function scopeOf(row: number, { headerRow }: FigJamTableNode) {
	return row === 0 && headerRow ? "col" : "row";
}

const LEFT_OUT = new Map<string, readonly [string, string]>([
	["HIDDEN", ["hidden layer", "hidden layers"]],
	["EXCLUDED", ["item that you left out", "items that you left out"]],
	["IMAGE", ["image", "images"]],
	["MEDIA", ["video or GIF", "videos and GIFs"]],
	["EMBED", ["embed", "embeds"]],
	["WIDGET", ["widget", "widgets"]],
	["DRAWING", ["drawing", "drawings"]],
	["STAMP", ["stamp", "stamps"]],
]);
const UNREADABLE = [
	"item that Hephaestus cannot read",
	"items that Hephaestus cannot read",
] as const;

function leftOutWords({ reason, count }: FigJamBoard["leftOut"][number]) {
	const [one, many] = LEFT_OUT.get(reason) ?? UNREADABLE;
	return `${formatNumber(count)} ${count === 1 ? one : many}`;
}

/** What Hephaestus holds of a board: which part, what is on it, what was not sent, and for how long. */
export function BoardFacts({
	board,
	partLink,
}: { board: FigJamBoard } & Pick<ItemLinks, "partLink">) {
	const now = useNow();
	const { extent, submissions, leftOut, expiresAt } = board;
	const groups = everyGroup(boardGroups(board));
	const titles = groups.flatMap((group) => {
		const title = titleOf(group);
		return title === undefined || !group.section ? [] : [{ title, id: group.section.id }];
	});
	const notes = groups.flatMap(notesOf);
	const stickies = notes.filter(({ form }) => form === "sticky").length;
	const others = notes.length - stickies;
	const tables = groups.reduce((sum, group) => sum + group.tables.length, 0);
	const connectors = groups.reduce((sum, group) => sum + group.connectors.length, 0);
	const authors = [
		...new Set(
			notes.flatMap(({ authorName }) => {
				const name = firstNonBlank(authorName);
				return name === undefined ? [] : [name];
			}),
		),
	];
	const counted = [
		counts(stickies, "sticky note", "sticky notes"),
		counts(others, "shape or text", "shapes and texts"),
		counts(tables, "table", "tables"),
		counts(connectors, "connector", "connectors"),
	].filter(hasText);
	const missing = leftOut.filter(({ reason }) => reason !== "NOT_PLACED");
	// The words of such a note are here. Only its cell is not known.
	const unplaced = leftOut.find(({ reason }) => reason === "NOT_PLACED");
	return (
		<dl data-agent-hidden aria-label="Board details" className={cn(styles.root, b.facts)}>
			<div>
				<dt>Submitted</dt>
				<dd>{extent === "WHOLE_PAGE" ? "A whole page" : "Part of a page"}</dd>
			</div>
			{titles.length > 0 && (
				<div>
					<dt>Sections</dt>
					<dd>
						<ul className="grid gap-1">
							{titles.map(({ title, id }) => (
								<li key={id}>
									{partLink ? (
										<InlineLink render={partLink(`section:${id}`)} tone="default">
											<bdi>{title}</bdi>
										</InlineLink>
									) : (
										<bdi>{title}</bdi>
									)}
								</li>
							))}
						</ul>
					</dd>
				</div>
			)}
			{counted.length > 0 && (
				<div>
					<dt>On the board</dt>
					<dd>{counted.join(" · ")}</dd>
				</div>
			)}
			{authors.length > 0 && (
				<div>
					<dt>Notes by</dt>
					<dd>
						<ul className="grid gap-1">
							{authors.map((author) => (
								<li key={author}>
									<bdi>{author}</bdi>
								</li>
							))}
						</ul>
					</dd>
				</div>
			)}
			{missing.length > 0 && (
				<div>
					<dt>Not sent</dt>
					<dd>
						<ul className="grid gap-1">
							{missing.map((entry) => (
								<li key={entry.reason}>{leftOutWords(entry)}</li>
							))}
						</ul>
					</dd>
				</div>
			)}
			{unplaced && (
				<div>
					<dt>Cell not known</dt>
					<dd>{counts(unplaced.count, "note on a table", "notes on a table")}</dd>
				</div>
			)}
			{submissions.length > 1 && (
				<div>
					<dt>Your submissions</dt>
					<dd>
						<ul className="grid gap-1">
							{submissions.map(({ revision, submittedAt }) => (
								<li key={revision}>
									<Timestamp at={submittedAt} now={now} />
								</li>
							))}
						</ul>
					</dd>
				</div>
			)}
			<div>
				<dt>Hephaestus deletes this submission</dt>
				<dd>
					<Timestamp at={expiresAt} />
				</dd>
			</div>
		</dl>
	);
}

function counts(count: number, one: string, many: string) {
	return count > 0 ? `${formatNumber(count)} ${count === 1 ? one : many}` : undefined;
}

function visibleBounds(box?: FigJamBounds): box is Required<FigJamBounds> {
	return (
		box?.x !== undefined &&
		box.y !== undefined &&
		box.width !== undefined &&
		box.height !== undefined &&
		box.width > 0 &&
		box.height > 0 &&
		[box.x, box.y, box.x + box.width, box.y + box.height].every(Number.isFinite)
	);
}

function stickyColor({ form, color }: FigJamNoteNode) {
	return form === "sticky" && hasText(color) && /^#[\da-f]{6}$/iu.test(color) ? color : undefined;
}

interface Placed {
	note: FigJamNoteNode;
	box: Required<FigJamBounds>;
}

/** CSS pixels per board unit at which the words fit their own box. A sticky note sets type no smaller than 13px. */
function legibleScale({ note, box }: Placed) {
	const words =
		15.5 * Math.sqrt(note.text.length) + (firstNonBlank(note.authorName) === undefined ? 0 : 24);
	return words / Math.sqrt(box.width * box.height);
}

function BoardNote({ note }: { note: FigJamNoteNode }) {
	const partLink = use(ItemPartLink);
	const paper = (
		<StickyNote
			note={{ text: note.text, author: firstNonBlank(note.authorName) }}
			fill={stickyColor(note)}
		/>
	);
	return partLink ? (
		<InlineLink className="grid" render={partLink(`sticky:${note.id}`)} tone="inherit">
			{paper}
		</InlineLink>
	) : (
		paper
	);
}

function Loose({ notes, title }: { notes: FigJamNoteNode[]; title?: string }) {
	return (
		<ul
			aria-label={title}
			className="grid grid-cols-[repeat(auto-fill,minmax(min(100%,12.5rem),1fr))] gap-3"
		>
			{notes.map((note) => (
				<li key={note.id} className="min-w-0">
					{note.form === "sticky" ? (
						<BoardNote note={note} />
					) : (
						<BoardEntry kind={note.form} text={note.text} />
					)}
				</li>
			))}
		</ul>
	);
}

function SectionNotes({
	notes,
	title,
	bounds,
}: {
	notes: FigJamNoteNode[];
	title?: string;
	bounds?: FigJamBounds;
}) {
	const placed = notes.flatMap((note): Placed[] =>
		visibleBounds(note.bounds) ? [{ note, box: note.bounds }] : [],
	);
	// One box without its section says nothing about where the note is.
	if (placed.length < 2 && !(placed.length === 1 && visibleBounds(bounds))) {
		return <Loose notes={notes} title={title} />;
	}
	const loose = notes.filter((note) => !visibleBounds(note.bounds));
	const boxes = placed.map(({ box }) => box);
	if (visibleBounds(bounds)) {
		boxes.push(bounds);
	}
	const x = Math.min(...boxes.map((box) => box.x));
	const y = Math.min(...boxes.map((box) => box.y));
	const width = Math.max(...boxes.map((box) => box.x + box.width)) - x;
	const height = Math.max(...boxes.map((box) => box.y + box.height)) - y;
	const scale = Math.min(1.25, Math.max(0.35, ...placed.map(legibleScale)));
	// Read rows from the top, and each row from its start.
	const row = Math.min(...placed.map(({ box }) => box.height)) / 2;
	const reading = [...placed].sort(
		(a, z) => Math.round(a.box.y / row) - Math.round(z.box.y / row) || a.box.x - z.box.x,
	);
	return (
		<>
			<div
				role="group"
				aria-label={title === undefined ? "Board layout" : `Layout of ${title}`}
				// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- A scrollable region has to be keyboard-reachable; axe's `scrollable-region-focusable` fails without it.
				tabIndex={0}
				className={b.scroller}
			>
				<ul
					aria-label={title}
					className={b.board}
					style={{
						"--board-min": `${width * scale}px`,
						"--board-max": `${width * Math.max(scale, 1)}px`,
						"--board-ratio": `${width} / ${height}`,
					}}
				>
					{reading.map(({ note, box }) => (
						<li
							key={note.id}
							className={b.placed}
							data-kind={note.form === "sticky" ? "sticky" : "other"}
							style={{
								"--at-x": `${((box.x - x) / width) * 100}%`,
								"--at-y": `${((box.y - y) / height) * 100}%`,
								"--wide": `${(box.width / width) * 100}%`,
								"--tall": `${(box.height / height) * 100}%`,
							}}
						>
							{note.form === "sticky" ? (
								<BoardNote note={note} />
							) : (
								<bdi className={b.words} data-kind={note.form}>
									{note.text}
								</bdi>
							)}
						</li>
					))}
				</ul>
			</div>
			{loose.length > 0 && (
				<div className="mt-4 grid gap-2">
					<p className={styles.subtitle}>The board gave no position for these notes.</p>
					<Loose notes={loose} />
				</div>
			)}
		</>
	);
}
