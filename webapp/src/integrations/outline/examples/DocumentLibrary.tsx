import { Pin, SortDescending } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import {
	type CardProps,
	type DocumentSummary,
	DocumentRow,
} from "@/integrations/outline/items/document/DocumentRow";
import { ListState } from "@/integrations/outline/items/document/ListState";
import { PinnedDocuments } from "./PinnedDocuments";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function DocumentLibrary({
	pins,
	rows,
}: {
	pins: readonly CardProps[];
	rows: readonly DocumentSummary[];
}) {
	return (
		<div className={styles.stack}>
			{pins.length > 0 && (
				<>
					<strong className={styles.row}>
						<Pin size={iconSize.action} />
						Pinned
					</strong>
					<PinnedDocuments documents={pins} />
				</>
			)}
			<strong className={styles.row}>
				Recent documents <SortDescending size={iconSize.action} />
			</strong>
			{rows.length === 0 ? (
				<ListState state="empty" />
			) : (
				rows.map((row) => <DocumentRow key={row.title} item={row} />)
			)}
		</div>
	);
}
