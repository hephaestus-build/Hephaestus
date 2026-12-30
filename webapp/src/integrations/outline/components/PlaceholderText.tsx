import styles from "@/integrations/outline/foundations/Colors.module.css";

export function PlaceholderText({ label, header = false }: { label: string; header?: boolean }) {
	return (
		<span className={styles.placeholderText} role="status" data-header={header}>
			<span className="sr-only">{label}</span>
		</span>
	);
}
