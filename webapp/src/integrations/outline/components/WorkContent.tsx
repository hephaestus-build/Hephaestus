import { use, useState } from "react";
import type {
	OutlineDetail,
	OutlineComment,
	ProviderOrigin,
	VisibleReference,
} from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { useNow } from "@/hooks/use-now";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";
import { WorkComparison, type ComparisonState } from "@/integrations/items/WorkComparison";
import { Done, History, Comment } from "@/integrations/outline/foundations/glyphs";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { asDate } from "@/lib/dates";
import { isAvailableReference, type PlaceReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import { Surface } from "./Surface";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface WorkContentProps {
	detail: OutlineDetail;
	origin: ProviderOrigin;

	place?: PlaceReference;
	level: 2 | 3;
}

const named = (person: VisibleReference) =>
	hasText(person.title?.trim()) || hasText(person.nativeLabel?.trim());

export function WorkContent({ detail, level, place, origin }: WorkContentProps) {
	const now = useNow();
	const sameSource = (person?: VisibleReference): person is VisibleReference =>
		isAvailableReference(person) &&
		person.origin.sourceKey === origin.sourceKey &&
		person.origin.provider === origin.provider;
	const { comments } = detail;
	const threads = commentThreads(comments.filter((entry) => sameSource(entry.author)));

	const Subheading = level === 2 ? "h3" : "h4";
	const { author, text, revision } = detail;
	const hasAuthor = sameSource(author) && named(author);
	function commentAuthor(person: VisibleReference) {
		if (named(person)) {
			return person;
		}
		return hasAuthor && refKey(author) === refKey(person) ? author : undefined;
	}
	const collection =
		isAvailableReference(place) &&
		place.origin.sourceKey === origin.sourceKey &&
		place.origin.provider === origin.provider &&
		place.kind === "docs.collection"
			? place
			: undefined;
	const published = asDate(detail.publishedAt);
	const hasRevision = hasText(revision?.trim());
	const hasBody = text !== undefined && text.trim() !== "";
	if (!collection && !hasAuthor && !published && !hasRevision && !hasBody && threads.length === 0) {
		return null;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className="min-w-0">
			<Heading className="sr-only">Document details</Heading>
			<Surface register="native">
				<div className={styles.paper}>
					<div className={styles.meta}>
						{collection && (
							<span className={styles.row}>
								<OutlineCollectionIcon
									name={firstNonBlank(collection.title, collection.nativeLabel, collection.path)}
									icon={detail.collectionIcon}
									color={detail.collectionColor}
								/>
								<ItemReference to={collection} level="named" textOnly quiet />
							</span>
						)}
						{hasAuthor && (
							<span>
								By <ItemReference to={author} level="named" quiet />
							</span>
						)}
						{published && (
							<span>
								Published <Timestamp at={published} now={now} format="absolute" />
							</span>
						)}
						{hasRevision && (
							<span>
								Revision <bdi>{revision}</bdi>
							</span>
						)}
					</div>
					{hasBody && (
						<div className={UNTRUSTED_MARKDOWN_PROSE} dir="auto">
							<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{text}</UntrustedMarkdown>
						</div>
					)}
					{threads.length > 0 && (
						<section className="mt-4 grid min-w-0 gap-3">
							<Subheading className={styles.row}>
								<Comment size={16} /> Comments
							</Subheading>
							{threads.map((thread) => (
								<div key={thread[0]?.id} className={styles.thread}>
									{thread.map((entry) => {
										const person = commentAuthor(entry.author);
										return (
											<div key={entry.id} className={styles.comment}>
												{person && <ItemReference to={person} level="mark" interactive={false} />}
												<div className={styles.commentBody}>
													<div className={styles.byline}>
														{person && (
															<>
																<ItemReference to={person} level="named" quiet textOnly /> ·{" "}
															</>
														)}
														<Timestamp at={entry.createdAt} now={now} format="absolute" />
														{entry.updatedAt > entry.createdAt && " (edited)"}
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
											</div>
										);
									})}
									{thread.map(
										({ id, resolvedAt, resolver }) =>
											resolvedAt && (
												<div key={`resolved-${id}`} className={styles.resolution}>
													<span>
														<Done size={16} className="me-1 inline-block align-text-bottom" />{" "}
														Resolved
														{sameSource(resolver) && (
															<>
																{" "}
																by <ItemReference to={resolver} level="named" quiet />
															</>
														)}{" "}
														· <Timestamp at={resolvedAt} now={now} format="absolute" />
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

export function DocumentRevisions({
	revisions,
	itemId,
	level,
}: {
	revisions: OutlineDetail["revisions"];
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
	const chronology = [...revisions].sort(chronological);
	return (
		<Surface register="native">
			<section className="grid min-w-0 gap-2">
				<Subheading className={styles.row}>
					<History size={16} /> Revision history
				</Subheading>
				<ol className="space-y-2">
					{chronology.map(({ id, author: editor, createdAt }, index) => {
						const previous = chronology[index - 1];
						const open = selected === id;
						return (
							<li key={id} className="min-w-0">
								<Collapsible
									open={open}
									onOpenChange={(next) => setSelected(next ? id : undefined)}
								>
									<div className="flex flex-wrap items-center gap-2 text-sm">
										<Timestamp at={createdAt} now={now} format="absolute" />
										<ItemReference to={editor} level="named" quiet />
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
			return <p role="status">This comparison is unavailable.</p>;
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
