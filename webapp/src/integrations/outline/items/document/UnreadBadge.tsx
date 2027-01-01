import styles from "@/integrations/outline/foundations/Colors.module.css";

export function UnreadBadge() {
	return <span className={styles.unread} role="img" aria-label="Unread" />;
}
