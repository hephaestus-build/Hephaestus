import type { OutlineDetail } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { useNow } from "@/hooks/use-now";
import { ItemReference } from "@/integrations/items/ItemReference";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { asDate } from "@/lib/dates";
import { isAvailableReference, type PlaceReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import { Surface } from "./Surface";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface WorkContentProps {
	detail: OutlineDetail;
	place?: PlaceReference;
	level: 2 | 3;
}

export function WorkContent({ detail, level, place }: WorkContentProps) {
	const now = useNow();
	const { author, text, revision } = detail;
	const hasAuthor =
		isAvailableReference(author) &&
		(hasText(author.title?.trim()) || hasText(author.nativeLabel?.trim()));
	const collection =
		isAvailableReference(place) && place.kind === "docs.collection" ? place : undefined;
	const published = asDate(detail.publishedAt);
	const hasRevision = hasText(revision?.trim());
	const hasBody = text !== undefined && text.trim() !== "";
	if (!collection && !hasAuthor && !published && !hasRevision && !hasBody) {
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
				</div>
			</Surface>
		</section>
	);
}
