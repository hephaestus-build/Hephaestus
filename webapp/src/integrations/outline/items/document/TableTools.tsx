import {
	InsertAbove,
	InsertBelow,
	InsertLeft,
	InsertRight,
	TableHeaderColumn,
	TableHeaderRow,
	TableMergeCells,
	TableSplitCells,
	TableColumnsDistribute,
} from "@/integrations/outline/foundations/glyphs";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function TableTools({ selection }: { selection: "row" | "column" | "cells" | "merged" }) {
	if (selection === "row") {
		return (
			<span className={styles.toolbar} role="img" aria-label="Header row, insert above or below">
				<TableHeaderRow />
				<i />
				<InsertAbove />
				<InsertBelow />
			</span>
		);
	}
	if (selection === "column") {
		return (
			<span
				className={styles.toolbar}
				role="img"
				aria-label="Header column, insert left or right, distribute columns"
			>
				<TableHeaderColumn />
				<i />
				<InsertLeft />
				<InsertRight />
				<i />
				<TableColumnsDistribute />
			</span>
		);
	}
	return (
		<span className={styles.toolbar}>
			{selection === "merged" ? (
				<>
					<TableSplitCells />
					Split cells
				</>
			) : (
				<>
					<TableMergeCells />
					Merge cells
				</>
			)}
		</span>
	);
}
