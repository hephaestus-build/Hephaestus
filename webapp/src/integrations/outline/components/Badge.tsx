import type { ReactNode } from "react";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Badge({
	tone = "neutral",
	children,
}: {
	tone?: "neutral" | "primary" | "yellow";
	children: ReactNode;
}) {
	return (
		<span className={styles.badge} data-tone={tone}>
			{children}
		</span>
	);
}
