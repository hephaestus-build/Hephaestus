import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Placeholder({ label }: { label: string }) {
	return (
		<span className={styles.placeholder} dir="auto">
			{label}
		</span>
	);
}
