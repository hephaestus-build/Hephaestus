import { cn } from "cn";
import { ArrowRightIcon } from "lucide-react";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Toggle } from "@/components/ui/toggle";
import type {
	Board,
	Piece,
	Register,
	Section,
	PieceId,
	Prefix,
} from "@/domain/integrations/contract/define-integration";
import { formatNumber } from "@/lib/numbers";
import { ReviewFrame } from "@/stories/ReviewFrame";
import s from "@/domain/integrations/NativeSurface.module.css";

const sections = [
	["brand", "Brand"],
	["kinds", "Kinds of work"],
	["lifecycle", "Lifecycle"],
	["activities", "Activity"],
	["people", "People and roles"],
	["references", "Places and references"],
	["evidence", "Evidence"],
	["compositions", "In Hephaestus"],
] as const satisfies readonly [Section, string][];

function Details({ piece }: { piece: Piece }) {
	const { availability } = piece;
	return (
		<div className="grid gap-1 py-2 text-sm wrap-anywhere">
			{piece.note !== undefined && <p>{piece.note}</p>}
			{availability.status === "example" ? (
				<p>Illustration only</p>
			) : (
				<p>
					{availability.status === "available" ? "The API supplies" : "The server needs to supply"}{" "}
					<code>{availability.field}</code>
				</p>
			)}
			<InlineLink className="w-fit" external href={piece.source} tone="prose">
				Source for {piece.label}
			</InlineLink>
		</div>
	);
}

export function SamplePair({ piece, register }: { piece: Piece; register: Register }) {
	return (
		<div
			className={cn("min-w-0", s.wrapper, register === "native" && s.paper)}
			data-source={piece.id.split("-")[0]}
		>
			<ReviewFrame id={piece.id} label={piece.label} details={<Details piece={piece} />}>
				<div className="w-full min-w-0 text-sm wrap-anywhere">{piece.render(register)}</div>
			</ReviewFrame>
		</div>
	);
}

function Lifecycles({ board, focusPiece }: { board: Board; focusPiece: (piece: Piece) => void }) {
	const pieces = new Map(board.pieces.map((piece) => [piece.id, piece]));
	return (
		<div className="grid min-w-0 gap-6">
			{board.flows.map((flow) => (
				<section key={flow.label} className="grid min-w-0 gap-2">
					<h3 className="text-sm font-semibold">{flow.label}</h3>
					<div className="@container/states grid min-w-0 overflow-clip rounded-lg border @4xl/board:grid-cols-2">
						{(["light", "dark"] as const).map((theme) => (
							<ol
								key={theme}
								aria-label={`${flow.label}, ${theme}`}
								className={cn(
									"grid min-w-0 content-start divide-y bg-background px-4 text-sm text-foreground",
									theme === "light" ? "light scheme-light" : "dark scheme-dark",
								)}
							>
								{flow.transitions.map((edge) => {
									const from = pieces.get(edge.from);
									const to = pieces.get(edge.to);
									if (!from || !to) {
										throw new Error(`Missing lifecycle state on ${edge.from} → ${edge.to}`);
									}
									return (
										<li
											key={`${edge.from}-${edge.to}-${edge.cause}`}
											className="@container/flow grid gap-2 py-4"
										>
											<div className="grid min-w-0 items-center gap-2 @[27rem]/flow:grid-cols-[minmax(0,1fr)_auto_minmax(0,1fr)]">
												<div className="grid min-w-0 justify-items-start gap-1">
													{from.render("compact")}
													<InlineLink
														size="xs"
														href="#provider-search"
														tone="muted"
														onClick={() => focusPiece(from)}
													>
														{from.id}
													</InlineLink>
												</div>
												<ArrowRightIcon
													size={16}
													aria-hidden
													className="rotate-90 text-muted-foreground @[27rem]/flow:rotate-0"
												/>
												<div className="grid min-w-0 justify-items-start gap-1">
													{to.render("compact")}
													<InlineLink
														size="xs"
														href="#provider-search"
														tone="muted"
														onClick={() => focusPiece(to)}
													>
														{to.id}
													</InlineLink>
												</div>
											</div>
											<p className="text-xs wrap-anywhere text-muted-foreground">{edge.cause}</p>
										</li>
									);
								})}
							</ol>
						))}
					</div>
				</section>
			))}
		</div>
	);
}

const highlights = {
	GH: ["GH-250", "GH-251", "GH-230"],
	GL: ["GL-200", "GL-201", "GL-165"],
	SL: ["SL-119", "SL-120", "SL-122"],
	OL: ["OL-132", "OL-131", "OL-128"],
	FG: ["FG-123", "FG-124", "FG-130"],
} satisfies Record<Prefix, PieceId[]>;
const batchSize = 12;

export function ProviderBoard({ board }: { board: Board }) {
	const [register, setRegister] = useState<Register>("native");
	const [width, setWidth] = useState<"full" | "phone">("full");
	const [chapter, setChapter] = useState<Section | "tour">("tour");
	const [query, setQuery] = useState("");
	const [limit, setLimit] = useState(batchSize);
	const search = query.trim().toLowerCase();
	const bySection = (section: Section) => board.pieces.filter((piece) => piece.section === section);
	const sectionsHere = sections.filter(([section]) => bySection(section).length > 0);
	const scenes = bySection("compositions");
	const tour = highlights[board.prefix]
		.map((id) => board.pieces.find((piece) => piece.id === id))
		.filter((piece) => piece !== undefined);
	const chapterPieces = chapter === "tour" ? tour : bySection(chapter);
	const results = search
		? board.pieces.filter((piece) =>
				[piece.id, piece.label, piece.note].some(
					(value) => value?.toLowerCase().includes(search) === true,
				),
			)
		: chapterPieces;
	const shown = results.slice(0, limit);
	const Mark = board.adapter.mark;
	const chapterTitle =
		chapter === "tour" ? "In use" : sectionsHere.find(([key]) => key === chapter)?.[1];
	const title = search ? "Search results" : chapterTitle;
	function select(section: Section | "tour") {
		setQuery("");
		setLimit(batchSize);
		setChapter(section);
	}
	function focusPiece(piece: Piece) {
		setQuery(piece.id);
		setLimit(batchSize);
	}
	return (
		<main className="mx-auto grid max-w-[96rem] grid-cols-1 gap-5 p-4 sm:px-8 sm:py-6">
			<header className="grid min-w-0 gap-3">
				<nav className="flex flex-wrap gap-4 text-sm">
					<InlineLink
						href="./?path=/story/integrations-overview--start-here"
						target="_top"
						tone="prose"
					>
						Providers
					</InlineLink>
					<InlineLink
						href="./?path=/story/integrations-items-overview--across-tools"
						target="_top"
						tone="prose"
					>
						Compare
					</InlineLink>
					<InlineLink
						href="./?path=/story/integrations-items-ladder--all-levels"
						target="_top"
						tone="prose"
					>
						Reference ladder
					</InlineLink>
				</nav>
				<div className="flex flex-wrap items-start justify-between gap-4">
					<div className="grid gap-2">
						<h1 className="flex flex-wrap items-center gap-3 text-2xl type-display sm:text-3xl">
							<Mark size={32} aria-hidden />
							{board.adapter.name}
						</h1>
						<p className="max-w-prose text-sm text-muted-foreground">{board.summary}</p>
					</div>
					<div className="grid w-full min-w-0 gap-1 sm:w-72">
						<Input
							id="provider-search"
							aria-label="Find a name or ID"
							type="search"
							value={query}
							onChange={(event) => {
								setQuery(event.target.value);
								setLimit(batchSize);
							}}
							placeholder={`Find a name or ID, such as ${board.pieces[0]?.id ?? board.prefix}`}
						/>
						<span role="status" className="text-xs text-muted-foreground tabular-nums">
							{search && `${formatNumber(results.length)} of `}
							{formatNumber(board.pieces.length)} examples
						</span>
					</div>
				</div>
			</header>
			<div className="z-10 flex min-w-0 flex-wrap items-center justify-between gap-3 border-y bg-background py-2 md:sticky md:top-0">
				<nav aria-label="On this board" className="flex min-w-0 flex-wrap gap-1">
					<Toggle
						size="sm"
						variant="default"
						pressed={!search && chapter === "tour"}
						onPressedChange={() => select("tour")}
					>
						In use
					</Toggle>
					{sectionsHere.map(([key, label]) => (
						<Toggle
							size="sm"
							key={key}
							variant="default"
							pressed={!search && chapter === key}
							onPressedChange={() => select(key)}
						>
							{label}
						</Toggle>
					))}
				</nav>
				<div className="flex flex-wrap items-center gap-2">
					<SegmentedControl
						aria-label="Presentation"
						value={register}
						onValueChange={(next) => setRegister(next ?? register)}
					>
						<SegmentedControlItem value="native">Native</SegmentedControlItem>
						<SegmentedControlItem value="compact">Compact</SegmentedControlItem>
					</SegmentedControl>
					<SegmentedControl
						aria-label="Width"
						value={width}
						onValueChange={(next) => setWidth(next ?? width)}
					>
						<SegmentedControlItem value="full">Full width</SegmentedControlItem>
						<SegmentedControlItem value="phone">Phone</SegmentedControlItem>
					</SegmentedControl>
				</div>
			</div>
			<section
				className={cn(
					"@container/board grid w-full min-w-0 grid-cols-1 gap-4 justify-self-center",
					width === "phone" && "max-w-[390px]",
				)}
			>
				<h2 className="flex flex-wrap items-baseline gap-2 text-lg font-semibold">
					{title}
					<span className="text-sm font-normal text-muted-foreground">
						{formatNumber(results.length)}
					</span>
				</h2>
				{chapter === "lifecycle" && !search && <Lifecycles board={board} focusPiece={focusPiece} />}
				{results.length === 0 && (
					<p>
						No pieces match this search.{" "}
						<InlineLink onClick={() => select(chapter)}>Clear search</InlineLink>
					</p>
				)}
				<div className="grid min-w-0 grid-cols-1 items-start gap-x-6 gap-y-5 @6xl/board:grid-cols-2">
					{shown.map((piece) => (
						<div
							key={piece.id}
							id={piece.id}
							className={cn(
								"min-w-0 scroll-mt-24",
								(piece.wide === true || (!search && chapter === "tour")) && "col-span-full",
							)}
						>
							<SamplePair piece={piece} register={register} />
						</div>
					))}
				</div>
				{shown.length < results.length && (
					<Button
						variant="outline"
						className="justify-self-start"
						onClick={() => setLimit(limit + batchSize)}
					>
						Show more ({formatNumber(results.length - shown.length)} left)
					</Button>
				)}
				{chapter === "tour" && !search && scenes.length > 2 && (
					<InlineLink onClick={() => select("compositions")}>
						See all {formatNumber(scenes.length)} compositions
					</InlineLink>
				)}
			</section>
		</main>
	);
}
