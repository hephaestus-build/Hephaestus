import type { ReactNode } from "react";
import type { EditorColor } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function TextColor({ children, tone }: { children: ReactNode; tone: EditorColor }) {
	return (
		<span className={styles.textColor} data-editor-color={tone}>
			{children}
		</span>
	);
}
