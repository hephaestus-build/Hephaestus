import { Fragment, use, useState, type ReactElement } from "react";
import type {
	OutlineDocument,
	OutlineComment,
	ProviderOrigin,
	VisibleReference,
} from "@/api/types.gen";
import { UntrustedMarkdown } from "@/components/patterns/content/UntrustedMarkdown";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { FindingTarget } from "@/domain/evidence/FindingTarget";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";
import { ArrivalTarget } from "@/domain/items/ArrivalTarget";
import { type PlaceReference, refKey } from "@/domain/items/item-reference";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { WorkComparison, type ComparisonState } from "@/domain/items/WorkComparison";
import { WorkWorkspace } from "@/domain/items/WorkLink";
import {
	isAvailableReference,
	isRemovedReference,
	isVisibleReference,
} from "@/domain/navigation/reference-visibility";
import { Done, History, Comment } from "@/integrations/outline/foundations/glyphs";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { asDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { Avatar } from "./Avatar";
import { contents, sections, headingText, type Section } from "./passages";
import { Surface } from "./Surface";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface WorkContentProps {
	detail: OutlineDocument;
	origin: ProviderOrigin;
	level: 2 | 3;
}

const faceColors = ["blue", "green", "pink", "violet", "orange"] as const;

/** Every account from this document's own source, by key, with the name and face it has anywhere on the page. */
export function documentPeople(
	{ author, comments, revisions }: OutlineDocument,
	origin: ProviderOrigin,
) {
	const sameSource = (person?: VisibleReference): person is VisibleReference =>
		isVisibleReference(person) &&
		person.origin.sourceKey === origin.sourceKey &&
		person.origin.provider === origin.provider;
	const named = new Map<string, VisibleReference>();
	for (const person of [
		author,
		...revisions.map((revision) => revision.author),
		...comments.flatMap((comment) => [comment.author, comment.resolver]),
	]) {
		if (
			sameSource(person) &&
			isAvailableReference(person) &&
			hasText(firstNonBlank(person.title, person.nativeLabel)) &&
			!named.has(refKey(person))
		) {
			named.set(refKey(person), person);
		}
	}
	return {
		sameSource,
		/** Undefined for an account with no name. A removed account never lends its old name. */
		known: (person?: VisibleReference) =>
			sameSource(person) && isAvailableReference(person) ? named.get(refKey(person)) : undefined,
	};
}

export function Face({
	person,
	fallback,
}: {
	person?: VisibleReference;
	fallback?: VisibleReference;
}) {
	const name = firstNonBlank(person?.title, person?.nativeLabel);
	const photo = address(person?.avatarUrl)?.href;
	let hash = 0;
	for (const char of person?.id ?? "") {
		hash = (hash * 31 + (char.codePointAt(0) ?? 0)) % 9973;
	}
	let label = "Unknown account";
	if (name !== undefined) {
		label = name;
	} else if (isRemovedReference(fallback)) {
		label = "Removed account";
	}
	return (
		<span className={styles.face}>
			{photo === undefined ? (
				<Avatar
					person={
						person && name !== undefined
							? { id: person.id, name, color: faceColors[hash % faceColors.length] ?? "slate" }
							: null
					}
				/>
			) : (
				<img
					aria-hidden
					alt=""
					src={photo}
					referrerPolicy="no-referrer"
					className={styles.avatar}
				/>
			)}
			<bdi>{label}</bdi>
		</span>
	);
}

function Passages({
	blocks,
	level,
	heading,
	documentText,
}: {
	blocks: readonly string[];
	level: 2 | 3;
	heading?: string;
	documentText?: string;
}) {
	return blocks.map((passage, index) => (
		<Fragment key={index}>
			<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{passage}</UntrustedMarkdown>
			<FindingTarget passage={passage} heading={heading} documentText={documentText} />
		</Fragment>
	));
}

/** The whole text. A link to a heading arrives at the heading with the text under it. */
function Sections({
	parts,
	level,
	heading,
}: {
	parts: readonly (string | Section)[];
	level: 2 | 3;
	heading?: string;
}) {
	return parts.map((part, index) =>
		typeof part === "string" ? (
			<Passages key={index} blocks={[part]} level={level} heading={heading} />
		) : (
			<ArrivalTarget key={index} part="PASSAGE" id={part.slug}>
				<Sections
					parts={part.parts}
					level={level}
					heading={
						part.slug !== "" && typeof part.parts[0] === "string"
							? headingText(part.parts[0])
							: undefined
					}
				/>
			</ArrivalTarget>
		),
	);
}

/** One heading of the document with the text under it, for a link to that part alone. */
export function DocumentPassage({
	blocks,
	level,
	documentText,
	review,
}: {
	blocks: readonly string[];
	level: 2 | 3;
	documentText: string;
	review?: ReactElement;
}) {
	return (
		<Surface register="native">
			<div data-agent-hidden className={styles.paper}>
				<div className={styles.document} dir="auto">
					{review && <div hidden>{review}</div>}
					<Passages blocks={blocks} level={level} documentText={documentText} />
				</div>
			</div>
		</Surface>
	);
}

export function WorkContent({ detail, level, origin }: WorkContentProps) {
	const now = useNow();
	const { sameSource, known } = documentPeople(detail, origin);
	const threads = commentThreads(detail.comments.filter((entry) => sameSource(entry.author)));
	const { text } = detail;
	const hasBody = text !== undefined && text.trim() !== "";
	const Heading = level === 2 ? "h2" : "h3";
	const Subheading = level === 2 ? "h3" : "h4";
	return (
		<section data-agent-hidden className="min-w-0">
			<Heading className="sr-only">Document</Heading>
			<Surface register="native">
				<div className={styles.paper}>
					{hasBody ? (
						<div className={styles.document} dir="auto">
							<Sections parts={sections(text)} level={level} />
						</div>
					) : (
						<p className={styles.document}>
							{text === undefined ? "Document text is unavailable." : "This document is empty."}
						</p>
					)}
					{threads.length > 0 && (
						<section className={styles.discussion}>
							<Subheading className={styles.row}>
								<Comment size={16} /> Comments
							</Subheading>
							{threads.map((thread) => (
								<div key={thread[0]?.id} className={styles.thread}>
									{thread.map((entry) => (
										<div key={entry.id} className={styles.commentBody}>
											<div className={styles.commentHead}>
												<Face person={known(entry.author)} fallback={entry.author} />
												<span>
													<Timestamp at={entry.createdAt} now={now} />
													{entry.updatedAt > entry.createdAt && " (edited)"}
												</span>
											</div>
											{hasText(entry.anchor) && (
												<blockquote className={styles.anchor} dir="auto">
													{entry.anchor}
												</blockquote>
											)}
											<p dir="auto" className="wrap-anywhere whitespace-pre-wrap">
												{entry.body}
											</p>
										</div>
									))}
									{thread.map(
										({ id, resolvedAt, resolver }) =>
											resolvedAt && (
												<div key={`resolved-${id}`} className={styles.resolved}>
													<Done size={16} />
													<span>
														Resolved
														{sameSource(resolver) && known(resolver) && (
															<>
																{" by "}
																<bdi>
																	{firstNonBlank(
																		known(resolver)?.title,
																		known(resolver)?.nativeLabel,
																	)}
																</bdi>
															</>
														)}
														{" · "}
														<Timestamp at={resolvedAt} now={now} />
													</span>
												</div>
											),
									)}
								</div>
							))}
						</section>
					)}
				</div>
			</Surface>
		</section>
	);
}

/** What Outline shows about a document beside its text. */
export function DocumentFacts({
	detail,
	revision,
	origin,
	place,
	header = false,
	partLink,
}: Omit<WorkContentProps, "level"> &
	Pick<ItemLinks, "partLink"> & {
		place?: PlaceReference;
		/** The revision that the text is of. */
		revision?: string;
		/** The page header already names the collection, the author and the publication. */
		header?: boolean;
	}) {
	const now = useNow();
	const { sameSource, known } = documentPeople(detail, origin);
	const author = header ? undefined : known(detail.author);
	const collection =
		!header && isAvailableReference(place) && sameSource(place) && place.kind === "docs.collection"
			? place
			: undefined;
	const published = header ? undefined : asDate(detail.publishedAt);
	const revisions = detail.revisions.filter((entry) => sameSource(entry.author));
	const latest = [...revisions].sort(chronological).at(-1);
	const editors = [
		...new Map(
			revisions.flatMap(({ author: editor }) => {
				const person = known(editor);
				return person ? [[refKey(person), person] as const] : [];
			}),
		).values(),
	];
	const threads = commentThreads(detail.comments.filter((entry) => sameSource(entry.author)));
	const resolved = threads.filter((thread) => thread.some((entry) => entry.resolvedAt)).length;
	const comments = threads.reduce((total, thread) => total + thread.length, 0);
	const shown = revisions.find(({ id }) => id === revision);
	const headings = contents(detail.text ?? "");
	const top = Math.min(...headings.map(({ rank }) => rank));
	if (!collection && !author && !published && !latest && comments === 0 && headings.length === 0) {
		return null;
	}
	return (
		<Surface register="compact" plain>
			<dl
				data-agent-hidden
				aria-label={header ? undefined : "Document details"}
				className={styles.facts}
			>
				{headings.length > 0 && (
					<div>
						<dt>Contents</dt>
						<dd>
							<ul className={styles.factList}>
								{headings.map(({ words, rank }) => (
									<li key={words} className={rank > top ? "ps-3" : undefined}>
										{partLink ? (
											<InlineLink render={partLink(`passage:${words}`)} tone="default">
												<bdi>{words}</bdi>
											</InlineLink>
										) : (
											<bdi>{words}</bdi>
										)}
									</li>
								))}
							</ul>
						</dd>
					</div>
				)}
				{collection && (
					<div>
						<dt>Collection</dt>
						<dd className={styles.row}>
							<OutlineCollectionIcon
								name={firstNonBlank(collection.title, collection.nativeLabel, collection.path)}
								icon={detail.collectionIcon}
								color={detail.collectionColor}
							/>
							<ProviderLink href={collection.url}>
								<bdi>
									{firstNonBlank(collection.title, collection.nativeLabel, collection.path)}
								</bdi>
							</ProviderLink>
						</dd>
					</div>
				)}
				{author && (
					<div>
						<dt>Author</dt>
						<dd>
							<Face person={author} />
						</dd>
					</div>
				)}
				{published && (
					<div>
						<dt>Published</dt>
						<dd>
							<Timestamp at={published} now={now} />
						</dd>
					</div>
				)}
				{latest && (
					<div>
						<dt>Last revision</dt>
						<dd>
							<Timestamp at={latest.createdAt} now={now} />
						</dd>
					</div>
				)}
				{shown && shown !== latest && (
					<div>
						<dt>Revision shown</dt>
						<dd>
							<Timestamp at={shown.createdAt} now={now} format="absolute" />
						</dd>
					</div>
				)}
				{editors.length > 0 && (
					<div>
						<dt>Revised by</dt>
						<dd>
							<ul className={styles.factList}>
								{editors.map((person) => (
									<li key={refKey(person)}>
										<Face person={person} />
									</li>
								))}
							</ul>
						</dd>
					</div>
				)}
				{comments > 0 && (
					<div>
						<dt>Comments</dt>
						<dd>
							{formatNumber(comments)}
							{resolved > 0 &&
								` · ${formatNumber(resolved)} resolved ${resolved === 1 ? "thread" : "threads"}`}
						</dd>
					</div>
				)}
			</dl>
		</Surface>
	);
}

export function DocumentRevisions({
	revisions,
	itemId,
	level,
}: {
	revisions: OutlineDocument["revisions"];
	itemId: string;
	level: 2 | 3;
}) {
	const now = useNow();
	const Subheading = level === 2 ? "h3" : "h4";
	const workspaceSlug = use(WorkWorkspace);
	const Comparison = use(WorkComparison);
	const [selected, setSelected] = useState<string>();

	if (revisions.length === 0) {
		return null;
	}
	const newestFirst = [...revisions].sort((a, b) => chronological(b, a));
	return (
		<Surface register="native" plain>
			<section className="grid min-w-0 gap-2">
				<Subheading className={styles.row}>
					<History size={16} /> Revision history
				</Subheading>
				<ol className="space-y-2">
					{newestFirst.map(({ id, author: editor, createdAt }, index) => {
						const previous = newestFirst[index + 1];
						const open = selected === id;
						return (
							<li key={id} className="min-w-0">
								<Collapsible
									open={open}
									onOpenChange={(next) => setSelected(next ? id : undefined)}
								>
									<div className="flex flex-wrap items-center gap-2 text-sm">
										<Face person={editor} />
										<Timestamp at={createdAt} now={now} />
										{Comparison && hasText(workspaceSlug) && previous && (
											<CollapsibleSummary>
												{open ? "Hide comparison" : "Compare with previous"}
											</CollapsibleSummary>
										)}
									</div>
									{Comparison && hasText(workspaceSlug) && previous && (
										<CollapsibleContent>
											<Comparison
												workspaceSlug={workspaceSlug}
												itemId={itemId}
												from={previous.id}
												to={id}
											>
												{(comparison) => <RevisionComparison comparison={comparison} />}
											</Comparison>
										</CollapsibleContent>
									)}
								</Collapsible>
							</li>
						);
					})}
				</ol>
			</section>
		</Surface>
	);
}

function chronological(a: { createdAt: Date }, b: { createdAt: Date }) {
	return a.createdAt.getTime() - b.createdAt.getTime();
}

function commentThreads(comments: OutlineComment[]) {
	const byId = new Map(comments.map((comment) => [comment.id, comment]));
	const groups = new Map<string, OutlineComment[]>();
	for (const comment of comments.sort(chronological)) {
		let root = comment;
		const seen = new Set<string>();
		while (hasText(root.parent) && !seen.has(root.id)) {
			seen.add(root.id);
			const parent = byId.get(root.parent);
			if (!parent) {
				break;
			}
			root = parent;
		}
		const thread = groups.get(root.id) ?? [];
		thread.push(comment);
		groups.set(root.id, thread);
	}
	return [...groups.values()];
}

function RevisionComparison({ comparison }: { comparison: ComparisonState }) {
	switch (comparison.status) {
		case "loading": {
			return <p role="status">Loading comparison…</p>;
		}
		case "unavailable": {
			return (
				<Alert variant="warning">
					<AlertTitle>We could not compare these revisions</AlertTitle>
					<AlertDescription>We could not get both of them from Outline.</AlertDescription>
					<AlertAction>
						<Button
							variant="outline"
							size="sm"
							pending={comparison.pending}
							focusableWhenDisabled
							onClick={comparison.onRetry}
						>
							Retry
						</Button>
					</AlertAction>
				</Alert>
			);
		}
		case "error": {
			return <QueryErrorAlert title="We could not load the comparison" {...comparison} />;
		}
		case "ready": {
			return comparison.before === comparison.after ? (
				<p>No text changes</p>
			) : (
				<div className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,17rem),1fr))] gap-3 py-2 text-sm wrap-anywhere">
					<div>
						<strong>Before</strong>
						<p dir="auto" className="whitespace-pre-wrap">
							{comparison.before}
						</p>
					</div>
					<div>
						<strong>After</strong>
						<p dir="auto" className="whitespace-pre-wrap">
							{comparison.after}
						</p>
					</div>
				</div>
			);
		}
	}
}
