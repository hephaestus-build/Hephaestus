import { Close } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function SearchHighlight({ query }: { query: string }) {
	return (
		<span className={styles.searchChip}>
			<bdi>{query}</bdi>
			<Close size={iconSize.disclosure} />
		</span>
	);
}
