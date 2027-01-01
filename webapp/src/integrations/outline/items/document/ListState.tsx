import { PlaceholderText } from "@/integrations/outline/components/PlaceholderText";
import { Warning, Disconnected } from "@/integrations/outline/foundations/glyphs";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function ListState({ state }: { state: "loading" | "offline" | "error" | "empty" }) {
	if (state === "loading") {
		return (
			<div className={styles.placeholders}>
				<PlaceholderText header label="Loading documents" />
				<PlaceholderText label="Loading details" />
			</div>
		);
	}
	if (state === "empty") {
		return <span className={styles.muted}>No results</span>;
	}
	return (
		<span className={styles.row}>
			{state === "offline" ? (
				<>
					<Disconnected />
					You’re offline.
				</>
			) : (
				<>
					<Warning />
					Could not load documents.
				</>
			)}
		</span>
	);
}
