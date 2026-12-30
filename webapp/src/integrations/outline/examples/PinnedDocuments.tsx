import { DocumentCard, type CardProps } from "@/integrations/outline/items/document/DocumentRow";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function PinnedDocuments({ documents }: { documents: readonly CardProps[] }) {
	if (documents.length === 0) {
		return null;
	}
	return (
		<div className={styles.pinned}>
			{documents.map((item) => (
				<DocumentCard key={item.page.title} {...item} />
			))}
		</div>
	);
}
