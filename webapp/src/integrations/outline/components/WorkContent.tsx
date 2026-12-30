import type { OutlineDetail } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { useNow } from "@/hooks/use-now";
import { asDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import { Avatar } from "./Avatar";
import { Surface } from "./Surface";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface WorkContentProps {
	detail: OutlineDetail;
	level: 2 | 3;
}

export function WorkContent({ detail, level }: WorkContentProps) {
	const now = useNow();
	const { author, text, revision } = detail;
	const name = isAvailableReference(author)
		? firstNonBlank(author.title?.trim(), author.nativeLabel?.trim())
		: undefined;
	const published = asDate(detail.publishedAt);
	const hasRevision = hasText(revision?.trim());
	const hasBody = text !== undefined && text.trim() !== "";
	if (!hasText(name) && !published && !hasRevision && !hasBody) {
		return null;
	}
	const Heading = level === 2 ? "h2" : "h3";
	return (
		<section data-agent-hidden className="min-w-0">
			<Heading className="sr-only">Document details</Heading>
			<Surface register="native">
				<div className={styles.paper}>
					<div className={styles.meta}>
						{author && hasText(name) && (
							<span className={styles.row}>
								<Avatar person={{ id: author.id, name, color: "slate" }} />
								<span>
									By{" "}
									<strong>
										<bdi>{name}</bdi>
									</strong>
								</span>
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
