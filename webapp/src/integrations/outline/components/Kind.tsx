import { iconSize } from "@/integrations/outline/foundations/tokens";
import { adapter } from "@/integrations/outline/integration";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Kind({ kind, label }: { kind: string; label: string }) {
	const Icon = adapter.kind(kind);
	return (
		<span className={styles.row}>
			{Icon && <Icon size={iconSize.regular} />}
			<bdi>{label}</bdi>
		</span>
	);
}
