import { cn } from "cn";
import { use, type ReactElement } from "react";
import type { FigJamDetail, FigJamElement, FigJamSection, FigJamBounds } from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import { FindingTarget } from "@/integrations/citations/FindingTarget";
import type { ItemLinks } from "@/integrations/define-integration";
import { JamCanvas, JamSection, StickyNote } from "@/integrations/figma/items/board/FigJam";
import { BoardEntry } from "@/integrations/figma/items/board/Preview";
import { ItemPartLink } from "@/integrations/items/ArrivalTarget";
import { asDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import b from "./WorkContent.module.css";
import styles from "@/integrations/figma/foundations/tokens.module.css";

interface WorkContentProps {
	detail: FigJamDetail;
	level: 2 | 3;
}

function boardSections({ sections }: FigJamDetail) {
	return sections
		.map((section) => ({
			...section,
			section,
			title: hasText(section.title?.trim()) ? section.title : undefined,
			entries: boardEntries(section),
		}))
		.filter(({ title, entries }) => hasText(title) || entries.length > 0);
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const sections = boardSections(detail);
	if (sections.length === 0) {
		return null;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className={cn(styles.root, "grid min-w-0 gap-3")}>
			<Heading className="sr-only">Board</Heading>
			<JamCanvas>
				<div className="grid gap-4">
					{sections.map(({ id, title, bounds, entries, section }, index) => (
						<div key={id === undefined ? index : `section-${id}`} className="grid min-w-0 gap-2">
							<JamSection name={title}>
								{entries.length > 0 ? (
									<SectionEntries entries={entries} title={title} bounds={bounds} />
								) : undefined}
							</JamSection>
							<FindingTarget section={section} />
						</div>
					))}
				</div>
			</JamCanvas>
		</section>
	);
}

/** One section, or one sticky note of it, for a link to that part alone. */
export function BoardPart({
	section,
	elementId,
	review,
}: {
	section: FigJamSection;
	elementId?: string;
	review?: ReactElement;
}) {
	const title = hasText(section.title?.trim()) ? section.title : undefined;
	const entries = boardEntries(section);
	const note = entries.filter(({ element }) => element?.id === elementId);
	return (
		<div data-agent-hidden className={styles.root}>
			<JamCanvas>
				<JamSection name={title}>
					{elementId === undefined ? (
						<SectionEntries entries={entries} title={title} bounds={section.bounds} />
					) : (
						<Loose entries={note} title={title} />
					)}
				</JamSection>
			</JamCanvas>
			{review && <div hidden>{review}</div>}
			<FindingTarget
				section={
					elementId === undefined
						? section
						: { ...section, elements: section.elements.filter(({ id }) => id === elementId) }
				}
			/>
		</div>
	);
}

/** What Figma records about a board that someone submitted. */
export function BoardFacts({
	detail,
	header = false,
	partLink,
}: Pick<WorkContentProps, "detail"> &
	Pick<ItemLinks, "partLink"> & {
		/** The page header already names who submitted the board and when. */
		header?: boolean;
	}) {
	const now = useNow();
	const { submittedBy } = detail;
	const submitter =
		!header && isAvailableReference(submittedBy)
			? firstNonBlank(submittedBy.title, submittedBy.nativeLabel)
			: undefined;
	const submitted = header ? undefined : asDate(detail.submittedAt);
	const sections = boardSections(detail);
	const titles = sections.flatMap(({ title, id }) => (title === undefined ? [] : [{ title, id }]));
	const entries = sections.flatMap((section) => section.entries);
	const stickies = entries.filter(({ element }) => !element || element.kind === "sticky").length;
	const others = entries.length - stickies;
	const authors = [...new Set(entries.flatMap(({ author }) => (hasText(author) ? [author] : [])))];
	if (submitter === undefined && !submitted && entries.length === 0 && titles.length === 0) {
		return null;
	}
	return (
		<dl
			data-agent-hidden
			aria-label={header ? undefined : "Board details"}
			className={cn(styles.root, b.facts)}
		>
			{submitter !== undefined && (
				<div>
					<dt>Submitted by</dt>
					<dd className={styles.inline}>
						<PersonAvatar
							size="sm"
							person={{
								name: submittedBy?.title,
								login: submittedBy?.nativeLabel,
								avatarUrl: address(submittedBy?.avatarUrl)?.href,
							}}
						/>
						<bdi>{submitter}</bdi>
					</dd>
				</div>
			)}
			{submitted && (
				<div>
					<dt>Submitted</dt>
					<dd>
						<Timestamp at={submitted} now={now} />
					</dd>
				</div>
			)}
			{titles.length > 0 && (
				<div>
					<dt>Sections</dt>
					<dd>
						<ul className="grid gap-1">
							{titles.map(({ title, id }, index) => (
								<li key={index}>
									{partLink && id !== undefined ? (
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
			{entries.length > 0 && (
				<div>
					<dt>On the board</dt>
					<dd>
						{[
							stickies > 0 &&
								`${formatNumber(stickies)} ${stickies === 1 ? "sticky note" : "sticky notes"}`,
							others > 0 && `${formatNumber(others)} other ${others === 1 ? "item" : "items"}`,
						]
							.filter(Boolean)
							.join(" · ")}
					</dd>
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
		</dl>
	);
}

interface Entry {
	text: string;
	element?: FigJamElement;
	author?: string;
}

// A submission can include the same words on several notes. Match each occurrence once.
function boardEntries({ elements, notes }: FigJamSection) {
	const entries: Entry[] = [];
	const remaining = new Map<string, number>();
	for (const element of elements) {
		const text = element.text.trim();
		if (text === "") {
			continue;
		}
		remaining.set(text, (remaining.get(text) ?? 0) + 1);
		const author = element.authorName?.trim();
		entries.push({ text: element.text, element, author: hasText(author) ? author : undefined });
	}
	for (const note of notes) {
		const text = note.trim();
		if (text === "") {
			continue;
		}
		const copies = remaining.get(text) ?? 0;
		if (copies > 0) {
			remaining.set(text, copies - 1);
		} else {
			entries.push({ text: note });
		}
	}
	return entries;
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

function stickyColor(element?: FigJamElement) {
	return element?.kind === "sticky" &&
		hasText(element.color) &&
		/^#[\da-f]{6}$/iu.test(element.color)
		? element.color
		: undefined;
}

type Placed = Entry & { element: FigJamElement; box: Required<FigJamBounds> };

/** CSS pixels per board unit at which the words fit their own box. A sticky note sets type no smaller than 13px. */
function legibleScale({ text, author, box }: Placed) {
	const words = 15.5 * Math.sqrt(text.length) + (author === undefined ? 0 : 24);
	return words / Math.sqrt(box.width * box.height);
}

function BoardNote({ element, text, author }: Entry) {
	const partLink = use(ItemPartLink);
	const note = <StickyNote note={{ text, author }} fill={stickyColor(element)} />;
	return partLink && element && hasText(element.id.trim()) ? (
		<InlineLink className="grid" render={partLink(`sticky:${element.id}`)} tone="inherit">
			{note}
		</InlineLink>
	) : (
		note
	);
}

function Loose({ entries, title }: { entries: Entry[]; title?: string }) {
	return (
		<ul
			aria-label={title}
			className="grid grid-cols-[repeat(auto-fill,minmax(min(100%,12.5rem),1fr))] gap-3"
		>
			{entries.map(({ text, element, author }, index) => (
				<li key={element ? `element-${element.id}` : index} className="min-w-0">
					{element && element.kind !== "sticky" ? (
						<BoardEntry kind={element.kind} text={text} />
					) : (
						<BoardNote text={text} author={author} element={element} />
					)}
				</li>
			))}
		</ul>
	);
}

function SectionEntries({
	entries,
	title,
	bounds,
}: {
	entries: Entry[];
	title?: string;
	bounds?: FigJamBounds;
}) {
	const placed = entries.flatMap((entry): Placed[] =>
		entry.element && visibleBounds(entry.element.bounds)
			? [{ ...entry, element: entry.element, box: entry.element.bounds }]
			: [],
	);
	// One box without its section says nothing about where the note is.
	if (placed.length < 2 && !(placed.length === 1 && visibleBounds(bounds))) {
		return <Loose entries={entries} title={title} />;
	}
	const loose = entries.filter(({ element }) => !visibleBounds(element?.bounds));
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
					{reading.map(({ text, element, author, box }) => (
						<li
							key={element.id}
							className={b.placed}
							data-kind={element.kind === "sticky" ? "sticky" : "other"}
							style={{
								"--at-x": `${((box.x - x) / width) * 100}%`,
								"--at-y": `${((box.y - y) / height) * 100}%`,
								"--wide": `${(box.width / width) * 100}%`,
								"--tall": `${(box.height / height) * 100}%`,
							}}
						>
							{element.kind === "sticky" ? (
								<BoardNote text={text} author={author} element={element} />
							) : (
								<bdi className={b.words} data-kind={element.kind}>
									{text}
								</bdi>
							)}
						</li>
					))}
				</ul>
			</div>
			{loose.length > 0 && (
				<div className="mt-4 grid gap-2">
					<p className={styles.subtitle}>The board gave no position for these notes.</p>
					<Loose entries={loose} />
				</div>
			)}
		</>
	);
}
