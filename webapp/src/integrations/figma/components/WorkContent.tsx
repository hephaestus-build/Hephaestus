import { cn } from "cn";
import type { FigJamDetail, FigJamElement, FigJamSection, FigJamBounds } from "@/api/types.gen";
import { adapter } from "@/integrations/figma/integration";
import { JamCanvas, JamSection, StickyNote } from "@/integrations/figma/items/board/FigJam";
import { BoardEntry } from "@/integrations/figma/items/board/Preview";
import { AccountRef } from "@/integrations/items/AccountRef";
import { ItemReference } from "@/integrations/items/ItemReference";
import { asDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/figma/foundations/tokens.module.css";

interface WorkContentProps {
	detail: FigJamDetail;
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const { submittedBy } = detail;
	const hasSubmitter =
		isAvailableReference(submittedBy) &&
		(hasText(submittedBy.title?.trim()) || hasText(submittedBy.nativeLabel?.trim()));
	const submitted = asDate(detail.submittedAt);
	const sections = detail.sections
		.map((section) => ({
			...section,
			title: hasText(section.title?.trim()) ? section.title : undefined,
			entries: boardEntries(section),
		}))
		.filter(({ title, entries }) => hasText(title) || entries.length > 0);
	const hasSubmission = hasSubmitter || submitted !== undefined;
	if (!hasSubmission && sections.length === 0) {
		return null;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className={cn(styles.root, "grid gap-3")}>
			<Heading className="sr-only">Board submission</Heading>
			{hasSubmission && (
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted-foreground">
					{hasSubmitter ? (
						<span>
							Submitted by <ItemReference to={submittedBy} level="named" quiet />
						</span>
					) : (
						<span>Submitted</span>
					)}
					{submitted && <Timestamp at={submitted} />}
				</div>
			)}
			{sections.length > 0 && (
				<JamCanvas>
					<div className="grid gap-4">
						{sections.map(({ id, title, bounds, entries }, index) => (
							<JamSection key={id === undefined ? index : `section-${id}`} name={title}>
								{entries.length > 0 ? (
									<SectionEntries entries={entries} title={title} bounds={bounds} />
								) : undefined}
							</JamSection>
						))}
					</div>
				</JamCanvas>
			)}
		</section>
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
		entries.push({ text: element.text, element, author: element.authorName?.trim() });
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

function SectionEntries({
	entries,
	title,
	bounds,
}: {
	entries: Entry[];
	title?: string;
	bounds?: FigJamBounds;
}) {
	const placed = entries.flatMap(({ element }, index) =>
		visibleBounds(element?.bounds)
			? [{ box: element.bounds, number: index + 1, fill: stickyColor(element) }]
			: [],
	);
	const layout = placed.length > 1 || (placed.length === 1 && visibleBounds(bounds));
	return (
		<>
			{layout && <BoardLayout placed={placed} bounds={bounds} />}
			<ul
				aria-label={title}
				className={cn(
					"grid gap-3",
					layout
						? "grid-cols-[repeat(auto-fit,minmax(min(100%,9.75rem),1fr))]"
						: "grid-cols-[repeat(auto-fit,minmax(min(100%,12.5rem),1fr))]",
				)}
			>
				{entries.map(({ text, element, author }, index) => (
					<li key={element ? `element-${element.id}` : index} className="min-w-0 space-y-1">
						{(layout || hasText(author)) && (
							<div className="flex items-center gap-2 text-xs">
								{layout && (
									<span className="inline-grid size-5 shrink-0 place-items-center rounded-full bg-foreground font-semibold text-background tabular-nums">
										{index + 1}
									</span>
								)}
								{hasText(author) && <AccountRef provider={adapter.provider} name={author} />}
							</div>
						)}
						{element && element.kind !== "sticky" ? (
							<BoardEntry kind={element.kind} text={text} />
						) : (
							<StickyNote note={{ text }} fill={stickyColor(element)} />
						)}
					</li>
				))}
			</ul>
		</>
	);
}

function BoardLayout({
	placed,
	bounds,
}: {
	placed: { box: Required<FigJamBounds>; number: number; fill?: string }[];
	bounds?: FigJamBounds;
}) {
	const boxes = placed.map(({ box }) => box);
	if (visibleBounds(bounds)) {
		boxes.push(bounds);
	}
	const x = Math.min(...boxes.map((box) => box.x));
	const y = Math.min(...boxes.map((box) => box.y));
	const width = Math.max(...boxes.map((box) => box.x + box.width)) - x;
	const height = Math.max(...boxes.map((box) => box.y + box.height)) - y;
	if (!Number.isFinite(width + height) || width <= 0 || height <= 0) {
		return null;
	}
	const unit = Math.max(width / 24, height / 12);
	return (
		<svg
			role="img"
			aria-label="Board layout by item number"
			className="mb-3 h-40 w-full"
			viewBox={`${x - unit} ${y - unit} ${width + unit * 2} ${height + unit * 2}`}
		>
			{placed.map(({ box, number, fill }) => (
				<g key={number}>
					<rect
						x={box.x}
						y={box.y}
						width={box.width}
						height={box.height}
						fill={fill ?? "none"}
						stroke="var(--graphite)"
						vectorEffect="non-scaling-stroke"
					/>
					<g transform={`translate(${box.x + box.width / 2} ${box.y + box.height / 2})`}>
						<circle
							r={unit}
							fill="var(--ink)"
							stroke="var(--paper)"
							vectorEffect="non-scaling-stroke"
						/>
						<text
							textAnchor="middle"
							dominantBaseline="central"
							fill="var(--paper)"
							fontSize={unit * 1.1}
						>
							{number}
						</text>
					</g>
				</g>
			))}
		</svg>
	);
}
