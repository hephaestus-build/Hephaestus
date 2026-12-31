import { cn } from "cn";
import { lazy, type ReactElement, type ReactNode } from "react";
import type { EvidenceDiff, EvidencePiece, EvidenceTurn } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { loadArtwork } from "@/integrations/artwork";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { tools } from "@/integrations/tools";
import { asDate, formatDate, formatTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";
import { BoardSelection } from "./BoardSelection";
import { Unavailable } from "./evidence-scope";
import type { CitationViews, VisibleTurn } from "./views";

function visibleTurn({ author, message, text, sentAt, edited }: EvidenceTurn, sourceKey: string) {
	if (
		!isAvailableReference(message) ||
		!isAvailableReference(author) ||
		message.origin.sourceKey !== sourceKey ||
		author.origin.sourceKey !== sourceKey ||
		message.state?.code === "DELETED"
	) {
		return;
	}
	const sent = asDate(sentAt);
	return { author, message, text, sent, edited, day: sent && formatDate(sent) };
}

function Turn({
	turn,
	suggestion,
	views,
}: {
	turn: VisibleTurn;
	suggestion?: string;
	views: CitationViews;
}) {
	const { author, text, sent } = turn;

	const byline = (
		<div className="flex flex-wrap items-baseline gap-x-2 gap-y-1">
			<ItemReference to={author} level="named" interactive={hasText(author.url)} />
			{sent && (
				<ProviderLink href={turn.message.url}>
					<time
						className="text-xs text-muted-foreground"
						title={`${formatDate(sent)}, ${formatTime(sent)}`}
						dateTime={sent.toISOString()}
					>
						<RelativeTime value={sent} tooltip={false} />
					</time>
				</ProviderLink>
			)}
		</div>
	);
	if (hasText(suggestion)) {
		return (
			<div className="grid min-w-0 gap-1">
				{byline}
				<strong className="text-xs font-medium text-muted-foreground">Suggested change</strong>
				<pre dir="ltr" className="rounded-md border p-2 text-xs whitespace-pre-wrap">
					{suggestion}
				</pre>
			</div>
		);
	}

	return views.Turn ? (
		<views.Turn turn={turn} byline={byline} />
	) : (
		<div className="grid min-w-0 gap-1">
			{byline}
			<p dir="auto" className="whitespace-pre-wrap">
				{text}
			</p>
		</div>
	);
}

function Diff({
	piece,
	children,
	annotation,
	views,
}: {
	piece: EvidenceDiff;
	annotation?: ReactElement;
	children?: ReactNode;
	views: CitationViews;
}) {
	const { source, side, startLine, endLine, hunk, comment, suggestion } = piece;
	if (!isAvailableReference(source)) {
		return <Unavailable />;
	}
	const { sourceKey } = source.origin;
	const selection =
		side === "NEW" || side === "OLD" ? ({ side, startLine, endLine } as const) : undefined;
	const location = selection
		? `${codeCitationLocator(piece)} · ${DIFF_SIDE_LABELS[selection.side]}`
		: codeCitationLocator(piece);
	const diff = { location, selection, text: hunk, lines: piece.lines, url: piece.url };
	const turn = comment && visibleTurn(comment, sourceKey);

	const note = turn && <Turn views={views} turn={turn} suggestion={suggestion} />;
	return (
		<>
			{views.Diff ? (
				<views.Diff
					annotation={annotation}
					diff={diff}
					path={piece.path}
					review={turn && { turn, suggestion }}
				>
					{note}
				</views.Diff>
			) : (
				<>
					<div dir="ltr">
						<bdi>{location}</bdi>
						<pre className="text-xs whitespace-pre-wrap">{hunk}</pre>
					</div>
					{note}
					{annotation}
				</>
			)}
			{piece.thread &&
			isAvailableReference(piece.thread.source) &&
			piece.thread.source.origin.sourceKey === sourceKey &&
			piece.thread.source.origin.provider === source.origin.provider &&
			piece.thread.source.kind === source.kind &&
			piece.thread.source.id === source.id ? (
				<Collapsible>
					<CollapsibleSummary>Show discussion</CollapsibleSummary>
					<CollapsibleContent>
						<Excerpt piece={piece.thread} views={views} />
						{piece.thread.omissions.map((text, index) => (
							<p key={index} className="text-xs text-muted-foreground">
								{text}
							</p>
						))}
					</CollapsibleContent>
				</Collapsible>
			) : (
				turn && children
			)}
		</>
	);
}

interface ContentProps {
	piece: Exclude<EvidencePiece, { kind: "UNAVAILABLE" | "QUOTE" }>;
	discussionLink?: ReactNode;
	annotation?: ReactElement;
}

const renderers = new Map(
	tools.map(({ provider }) => [
		provider,
		lazy(async () => {
			const art = await loadArtwork(provider);
			const views = await art?.citations?.();
			return { default: (props: ContentProps) => <Excerpt {...props} views={views} /> };
		}),
	]),
);

export function Content(props: ContentProps) {
	const { source, kind } = props.piece;
	if (!isAvailableReference(source)) {
		return <Unavailable />;
	}
	const Renderer = kind === "HEADER" ? undefined : renderers.get(source.origin.provider);
	return Renderer ? <Renderer {...props} /> : <Excerpt {...props} />;
}

const plain: CitationViews = {};

function Excerpt({
	piece,
	discussionLink,
	annotation,
	views = plain,
}: ContentProps & { views?: CitationViews }) {
	const { source } = piece;
	if (!isAvailableReference(source)) {
		return <Unavailable />;
	}
	const { sourceKey } = source.origin;
	switch (piece.kind) {
		case "DIFF": {
			return (
				<Diff views={views} piece={piece} annotation={annotation}>
					{discussionLink}
				</Diff>
			);
		}
		case "MESSAGE":
		case "THREAD": {
			if (
				piece.kind === "MESSAGE" &&
				piece.turns.length === 0 &&
				piece.selected === -1 &&
				piece.omissions.length > 0
			) {
				return annotation ?? null;
			}
			const turns = piece.turns.map((turn) => visibleTurn(turn, sourceKey));
			if (!turns[piece.selected]) {
				return (
					<>
						<Unavailable />
						{annotation}
					</>
				);
			}
			const authors = turns.flatMap((turn) => (turn ? [turn.author] : []));
			const list = (expanded: boolean) => (
				<ol className={cn("grid min-w-0 grid-cols-1 gap-2", views.surface)}>
					{turns.map((turn, index) => {
						if (!turn || (!expanded && index !== piece.selected)) {
							return null;
						}
						const selected = index === piece.selected;
						return (
							<li
								key={turn.message.id}
								className={cn(
									"grid min-w-0 grid-cols-1 gap-1 border-s-2 ps-2",
									selected ? "border-brand" : "border-transparent",
								)}
							>
								{views.groupByDay === true &&
									turn.day !== undefined &&
									(!expanded || turn.day !== turns[index - 1]?.day) && (
										<span className="text-xs text-muted-foreground">{turn.day}</span>
									)}
								{selected && (
									<span className="text-xs font-medium text-muted-foreground">
										{piece.kind === "THREAD" ? "Cited comment" : "Cited message"}
									</span>
								)}
								<Turn views={views} turn={turn} />
								{turn.sent === undefined && address(turn.message.url) && (
									<div className="text-xs">
										<ItemReference to={turn.message} level="short" />
									</div>
								)}
								{selected && annotation}
							</li>
						);
					})}
				</ol>
			);
			return (
				<ItemScope items={authors}>
					{piece.kind === "THREAD" && hasText(piece.path) && piece.line !== undefined && (
						<code className="text-xs wrap-anywhere" dir="ltr">
							{codeCitationLocator({ path: piece.path, startLine: piece.line })}
							{(piece.side === "NEW" || piece.side === "OLD") &&
								` · ${DIFF_SIDE_LABELS[piece.side]}`}
						</code>
					)}
					{piece.kind === "THREAD" && typeof piece.resolved === "boolean" && (
						<div>
							{views.Resolution ? (
								<views.Resolution resolved={piece.resolved} />
							) : (
								<span>{piece.resolved ? "Resolved" : "Unresolved"}</span>
							)}
						</div>
					)}
					{piece.kind === "MESSAGE" &&
					turns.some((turn, index) => turn !== undefined && index !== piece.selected) ? (
						<Collapsible>
							{({ open }) => (
								<>
									{list(open)}
									<CollapsibleSummary>{open ? "Hide context" : "Show context"}</CollapsibleSummary>
								</>
							)}
						</Collapsible>
					) : (
						list(true)
					)}
				</ItemScope>
			);
		}
		case "PASSAGE": {
			if (views.Passage) {
				return (
					<views.Passage
						headings={piece.headings}
						text={piece.text}
						quote={piece.quote}
						annotation={annotation}
					/>
				);
			}
			return (
				<>
					<blockquote dir="auto" className="whitespace-pre-wrap">
						{piece.text}
					</blockquote>
					{annotation}
				</>
			);
		}
		case "SECTION": {
			return views.Selection ? (
				<BoardSelection piece={piece} Selection={views.Selection} annotation={annotation} />
			) : (
				(annotation ?? null)
			);
		}
		case "HEADER": {
			return (
				<>
					<ItemReference to={source} level="preview" />
					{(piece.base ?? piece.head) && (
						<div className="flex min-w-0 flex-wrap gap-x-3 gap-y-1 text-xs">
							{piece.head && (
								<span>
									From <ItemReference to={piece.head} level="named" />
								</span>
							)}
							{piece.base && (
								<span>
									Into <ItemReference to={piece.base} level="named" />
								</span>
							)}
						</div>
					)}
					{piece.checks.length > 0 && (
						<ItemScope items={piece.checks}>
							<ul aria-label="Checks" className="grid min-w-0 divide-y">
								{piece.checks.map((check, index) => (
									<li className="min-w-0 py-2" key={index}>
										<ItemReference to={check} level="rich" />
									</li>
								))}
							</ul>
						</ItemScope>
					)}
				</>
			);
		}
		case "COMMENT": {
			const sent = asDate(piece.sentAt);
			const { text } = piece;
			return (
				<>
					<span className="text-xs font-medium">
						{sent ? (
							<>
								Hephaestus sent feedback{" "}
								<time
									title={`${formatDate(sent)}, ${formatTime(sent)}`}
									dateTime={sent.toISOString()}
								>
									<RelativeTime value={sent} tooltip={false} />
								</time>
							</>
						) : (
							"Preview of feedback from Hephaestus"
						)}
					</span>
					{views.Comment ? (
						<views.Comment to={source} facts={{ evidence: { kind: "comment", text } }} />
					) : (
						<blockquote dir="auto" className="whitespace-pre-wrap">
							{text}
						</blockquote>
					)}
				</>
			);
		}
	}
}
