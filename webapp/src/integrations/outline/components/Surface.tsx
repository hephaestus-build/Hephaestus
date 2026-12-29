import type { ReactNode } from "react";
import type { Register } from "@/integrations/define-integration";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface SurfaceProps {
	register: Register;
}

export function Surface({ register, children }: SurfaceProps & { children: ReactNode }) {
	return (
		<div className={styles.surface} data-register={register}>
			{children}
		</div>
	);
}
