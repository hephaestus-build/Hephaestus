import { cn } from "cn";
import type { ReactNode } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { isAvailableReference } from "@/lib/item-reference";

import type { EvidenceDiff, EvidencePiece, EvidenceTurn } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { GitHubComment } from "@/integrations/github/components/Comment";
import { GitHubDiff, type GitHubDiffData } from "@/integrations/github/components/Diff";
import { NativeEvidence as GitHubEvidence } from "@/integrations/github/components/Preview";
import { State as GitHubStatus } from "@/integrations/github/components/State";
import { conversation } from "@/integrations/github/components/states";
import { Badge as GitLabBadge } from "@/integrations/gitlab/components/Badge";
import { GitLabDiff } from "@/integrations/gitlab/components/Diff";
import { GitLabNote } from "@/integrations/gitlab/components/Note";
import { discussion } from "@/integrations/gitlab/components/states";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { DocumentExcerpt } from "@/integrations/outline/items/document/Preview";
import { SlackMessage } from "@/integrations/slack/items/thread/Message";
import { slackSurface } from "@/integrations/slack/items/thread/Preview";
import { asDate, formatDate, formatDateTime, formatTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { problemStatusOf } from "@/lib/problem-detail";
import { firstNonBlank, hasText } from "@/lib/text";

import { BoardSelection } from "./BoardSelection";
import type { EvidenceState } from "./readers";

function Unavailable() {
	return <p className="text-sm text-muted-foreground">This evidence isn’t available.</p>;
}

function visibleTurn({ author, message, text, sentAt }: EvidenceTurn, sourceKey: string) {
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
	return { author, message, text, sent, day: sent && formatDate(sent) };
}

function Turn({
	turn,
	suggestion,
}: {
	turn: NonNullable<ReturnType<typeof visibleTurn>>;
	suggestion?: string;
}) {
	const { author, message, text, sent } = turn;
	const { provider } = message.origin;
	const when = sent && formatDateTime(sent);
	const photo = address(author.avatarUrl)?.href;
	const name = firstNonBlank(author.title, author.nativeLabel);
	const byline = (
		<div className="flex flex-wrap items-baseline gap-x-2 gap-y-1">
			<ItemReference to={author} level="named" interactive={hasText(author.url)} />
			{sent && (
				<time className="text-xs text-muted-foreground" dateTime={sent.toISOString()}>
					{when}
				</time>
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
	if (provider === "SLACK") {
		return (
			<SlackMessage
				message={{
					state: message.state?.code === "EDITED" ? "edited" : "sent",
					text,
					author: hasText(name) ? { name, photo } : undefined,
					time: sent && formatTime(sent).toUpperCase(),
				}}
			/>
		);
	}
	if (provider === "GITHUB" && hasText(author.nativeLabel)) {
		return (
			<GitHubComment
				comment={{
					author: { kind: "person", login: author.nativeLabel, avatar: photo },
					when,
					body: text,
				}}
			/>
		);
	}
	if (provider === "GITLAB" && hasText(author.title) && hasText(author.nativeLabel)) {
		return (
			<GitLabNote
				register="native"
				note={{
					text,
					age: when,
					author: { name: author.title, handle: author.nativeLabel, avatarUrl: photo },
				}}
			/>
		);
	}
	return (
		<div className="grid min-w-0 gap-1">
			{byline}
			{provider === "GITLAB" ? (
				<GitLabNote register="native" note={{ text }} />
			) : (
				<p dir="auto" className="whitespace-pre-wrap">
					{text}
				</p>
			)}
		</div>
	);
}

function Diff({ piece, children }: { piece: EvidenceDiff; children?: ReactNode }) {
	const { source, side, startLine, endLine, hunk, comment, suggestion } = piece;
	if (!isAvailableReference(source)) {
		return <Unavailable />;
	}
	const { provider, sourceKey } = source.origin;
	const selection: GitHubDiffData["selection"] =
		side === "NEW" || side === "OLD" ? { side, startLine, endLine } : undefined;
	const location = selection
		? `${codeCitationLocator(piece)} · ${DIFF_SIDE_LABELS[selection.side]}`
		: codeCitationLocator(piece);
	const diff = { location, selection, text: hunk };
	const turn = comment && visibleTurn(comment, sourceKey);
	return (
		<>
			{provider === "GITHUB" && (
				<GitHubDiff
					diff={diff}
					review={
						turn
							? {
									author: {
										kind: "person",
										login:
											firstNonBlank(turn.author.nativeLabel, turn.author.title) ??
											turn.author.noun.one,
										avatar: address(turn.author.avatarUrl)?.href,
									},
									when: turn.sent && formatDateTime(turn.sent),
									body: turn.text,
									suggestion,
								}
							: undefined
					}
				/>
			)}
			{provider === "GITLAB" && (
				<GitLabDiff
					diff={{ ...diff, location: selection ? piece.path : location }}
					register="native"
				/>
			)}
			{provider !== "GITHUB" && provider !== "GITLAB" && (
				<div dir="ltr">
					<bdi>{location}</bdi>
					<pre className="text-xs whitespace-pre-wrap">{hunk}</pre>
				</div>
			)}
			{turn && (
				<>
					{provider !== "GITHUB" && <Turn turn={turn} suggestion={suggestion} />}
					{children}
				</>
			)}
		</>
	);
}

function Resolution({ provider, resolved }: { provider: string; resolved: boolean }) {
	if (provider === "GITHUB") {
		return <GitHubStatus state={resolved ? conversation.RESOLVED : conversation.UNRESOLVED} />;
	}
	if (provider === "GITLAB") {
		return (
			<GitLabBadge register="native" value={resolved ? discussion.resolved : discussion.open} />
		);
	}
	return <span>{resolved ? "Resolved" : "Unresolved"}</span>;
}

function Content({
	piece,
	discussionLink,
}: {
	piece: Exclude<EvidencePiece, { kind: "UNAVAILABLE" | "QUOTE" }>;
	discussionLink?: ReactNode;
}) {
	const { source } = piece;
	if (!isAvailableReference(source)) {
		return <Unavailable />;
	}
	const { provider, sourceKey } = source.origin;
	switch (piece.kind) {
		case "DIFF": {
			return <Diff piece={piece}>{discussionLink}</Diff>;
		}
		case "MESSAGE":
		case "THREAD": {
			if (
				piece.kind === "MESSAGE" &&
				piece.turns.length === 0 &&
				piece.selected === -1 &&
				piece.omissions.length > 0
			) {
				return null;
			}
			const turns = piece.turns.map((turn) => visibleTurn(turn, sourceKey));
			if (!turns[piece.selected]) {
				return <Unavailable />;
			}
			const authors = turns.flatMap((turn) => (turn ? [turn.author] : []));
			return (
				<ItemScope items={authors}>
					{piece.kind === "THREAD" && typeof piece.resolved === "boolean" && (
						<div>
							<Resolution provider={provider} resolved={piece.resolved} />
						</div>
					)}
					<ol
						className={cn("grid min-w-0 grid-cols-1 gap-2", provider === "SLACK" && slackSurface)}
					>
						{turns.map((turn, index) => {
							if (!turn) {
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
									{provider === "SLACK" &&
										turn.day !== undefined &&
										turn.day !== turns[index - 1]?.day && (
											<span className="text-xs text-muted-foreground">{turn.day}</span>
										)}
									{selected && (
										<span className="text-xs font-medium text-muted-foreground">
											{piece.kind === "THREAD" ? "Cited comment" : "Cited message"}
										</span>
									)}
									<Turn turn={turn} />
									{address(turn.message.url) && (
										<div className="text-xs">
											<ItemReference to={turn.message} level="short" />
										</div>
									)}
								</li>
							);
						})}
					</ol>
				</ItemScope>
			);
		}
		case "PASSAGE": {
			if (provider === "OUTLINE") {
				const document =
					source.place && !isAvailableReference(source.place)
						? { ...source, path: undefined }
						: source;
				return (
					<DocumentExcerpt
						to={document}
						headings={piece.headings}
						text={piece.text}
						quote={piece.quote}
					/>
				);
			}
			return (
				<blockquote dir="auto" className="whitespace-pre-wrap">
					{piece.text}
				</blockquote>
			);
		}
		case "SECTION": {
			return <BoardSelection piece={piece} />;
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
								Hephaestus sent feedback on{" "}
								<time dateTime={sent.toISOString()}>{formatDateTime(sent)}</time>
							</>
						) : (
							"Preview of feedback from Hephaestus"
						)}
					</span>
					{provider === "GITHUB" && (
						<GitHubEvidence to={source} facts={{ evidence: { kind: "comment", text } }} />
					)}
					{provider === "GITLAB" && <GitLabNote register="native" note={{ text }} />}
					{provider !== "GITHUB" && provider !== "GITLAB" && (
						<blockquote dir="auto" className="whitespace-pre-wrap">
							{text}
						</blockquote>
					)}
				</>
			);
		}
	}
}

/** Render the one occurrence that the server released. Its omissions describe this copy. */
export function EvidenceExcerpt({
	state,
	discussion: discussionLink,
}: {
	state: EvidenceState;
	discussion?: ReactNode;
}) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading evidence…">
				<div className="grid gap-2">
					<Skeleton className="h-4 w-2/3" aria-hidden />
					<Skeleton className="h-16 w-full" aria-hidden />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="Couldn’t load this evidence"
				error={{ status: problemStatusOf(state.error) }}
				onRetry={state.onRetry}
				pending={state.pending}
				retrySubject="evidence"
			/>
		);
	}
	const { piece } = state;
	if (
		piece.kind === "UNAVAILABLE" ||
		(piece.kind !== "QUOTE" && !isAvailableReference(piece.source))
	) {
		return <Unavailable />;
	}
	const observed = piece.kind !== "QUOTE" && asDate(piece.observedAt);
	return (
		<figure
			data-agent-hidden
			className="grid min-w-0 grid-cols-1 gap-3 rounded-lg border bg-card p-3 text-start text-sm wrap-anywhere text-foreground"
		>
			{piece.kind === "QUOTE" ? (
				<blockquote className="border-s-2 ps-3 whitespace-pre-wrap" dir="auto">
					{piece.quote}
				</blockquote>
			) : (
				<>
					{piece.kind !== "HEADER" && (
						<div>
							<ItemReference to={piece.source} level="placed" />
						</div>
					)}
					<Content piece={piece} discussionLink={discussionLink} />
				</>
			)}
			<figcaption className="grid min-w-0 gap-1 text-xs text-muted-foreground empty:hidden">
				{observed instanceof Date && (
					<span>
						Observed <time dateTime={observed.toISOString()}>{formatDateTime(observed)}</time>
					</span>
				)}
				{piece.omissions.map((omission, index) => (
					<p key={index} dir="auto">
						{omission}
					</p>
				))}
				{piece.kind !== "QUOTE" && hasText(piece.version) && (
					<Collapsible>
						<CollapsibleSummary>Version</CollapsibleSummary>
						<CollapsibleContent>
							<code dir="ltr">{piece.version}</code>
						</CollapsibleContent>
					</Collapsible>
				)}
			</figcaption>
		</figure>
	);
}
