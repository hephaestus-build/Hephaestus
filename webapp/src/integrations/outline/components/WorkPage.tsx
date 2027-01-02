import { cn } from "cn";
import type { OutlineDocument } from "@/api/types.gen";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { describeRef, emptyScope } from "@/domain/items/ladder";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { adapter } from "@/integrations/outline/artwork";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { asDate } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { firstNonBlank } from "@/lib/text";
import { Badge } from "./Badge";
import { Surface } from "./Surface";
import { Timestamp } from "./Timestamp";
import { DocumentFacts, documentPeople, Face, WorkContent } from "./WorkContent";
import layout from "@/domain/items/item-page.module.css";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface WorkPageProps extends ItemParts {
	detail: OutlineDocument;
}

/** An Outline document with its collection, publication details, sections, and comments. */
export function WorkPage({
	reference,
	level,
	revision,
	review,
	links,
	history,
	open,
	partLink,
	detail,
}: WorkPageProps) {
	const now = useNow();
	const { origin, place, state, kind } = reference;
	const { sameSource, known } = documentPeople(detail, origin);
	const author = known(detail.author);
	const collection =
		isAvailableReference(place) && sameSource(place) && place.kind === "docs.collection"
			? place
			: undefined;
	const collectionName = firstNonBlank(
		collection?.title,
		collection?.nativeLabel,
		collection?.path,
	);
	const published = asDate(detail.publishedAt);
	const status = state && adapter.state(kind, state.code);
	// The publication line already says that a published document is published.
	const shownState = state?.code === "PUBLISHED" && published ? undefined : state;
	const Heading = level === 2 ? "h1" : "h2";
	return (
		<article className={cn(layout.page, "grid min-w-0 gap-6")}>
			<Surface register="native" plain>
				<header className={styles.pageHead}>
					{collection && collectionName !== undefined && (
						<span className={styles.path}>
							<bdi>
								<OutlineCollectionIcon
									name={collectionName}
									icon={detail.collectionIcon}
									color={detail.collectionColor}
									expanded
								/>
								<ProviderLink href={collection.url}>{collectionName}</ProviderLink>
							</bdi>
						</span>
					)}
					<Heading className={styles.pageTitle} dir="auto">
						{describeRef(reference, "named", emptyScope).label}
					</Heading>
					<div className={styles.meta}>
						{shownState &&
							(shownState.code === "DRAFT" ? (
								<Badge>{shownState.name}</Badge>
							) : (
								<span className={styles.row}>
									{status && <status.icon size={iconSize.metadata} className={status.ink} />}
									<bdi>{status?.label ?? shownState.name}</bdi>
								</span>
							))}
						{(author ?? published) && (
							<span className={styles.row}>
								{author && <Face person={author} />}
								{published && (
									<span>
										{author ? "published " : "Published "}
										<Timestamp at={published} now={now} />
									</span>
								)}
							</span>
						)}
						{open && <span>{open}</span>}
					</div>
				</header>
			</Surface>
			<div className={layout.columns}>
				<div className={layout.review}>{review}</div>
				<div className={cn(layout.content, "grid min-w-0 gap-6")}>
					<WorkContent detail={detail} origin={origin} level={level} />
					{history}
				</div>
				<aside aria-label="Document details" className="grid min-w-0 gap-6">
					<DocumentFacts
						detail={detail}
						revision={revision}
						origin={origin}
						place={place}
						partLink={partLink}
						header
					/>
					{links}
				</aside>
			</div>
		</article>
	);
}
