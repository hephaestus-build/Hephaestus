import { cn } from "cn";
import type { OutlineDetail } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import type { ItemParts } from "@/integrations/define-integration";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { adapter } from "@/integrations/outline/artwork";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { asDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { Badge } from "./Badge";
import { Surface } from "./Surface";
import { Timestamp } from "./Timestamp";
import { DocumentFacts, documentPeople, Face, WorkContent } from "./WorkContent";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface WorkPageProps extends ItemParts {
	detail: OutlineDetail;
}

/**
 * A document as Outline opens it: its collection, its title, who published it and when, then the
 * text and the comments. The facts stand beside it from 1024 px on a page, and below it in a drawer.
 */
export function WorkPage({
	reference,
	level,
	density,
	asOf,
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
		<article className="grid min-w-0 gap-6">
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
						<span>
							As of <Timestamp at={asOf} now={now} />
						</span>
						{open && <span>{open}</span>}
					</div>
				</header>
			</Surface>
			<div
				className={cn(
					"grid min-w-0 items-start gap-6",
					density === "page" && "lg:grid-cols-[minmax(0,1fr)_16rem]",
				)}
			>
				<div className="grid min-w-0 gap-6">
					{review}
					<WorkContent detail={detail} origin={origin} level={level} />
					{history}
				</div>
				<aside aria-label="Document details" className="grid min-w-0 gap-6">
					<DocumentFacts
						detail={{ ...detail, revision: revision ?? detail.revision }}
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
