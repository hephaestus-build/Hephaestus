import type { ReactNode } from "react";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Text({
	children,
	size = "medium",
	tone = "primary",
	weight = "regular",
}: {
	children: ReactNode;
	size?: "xsmall" | "small" | "medium" | "large" | "xlarge";
	tone?: "primary" | "secondary" | "tertiary";
	weight?: "regular" | "medium" | "bold";
}) {
	return (
		<span className={styles.text} data-size={size} data-tone={tone} data-weight={weight} dir="auto">
			{children}
		</span>
	);
}
