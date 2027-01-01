import { cn } from "cn";
import type { ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface SurfaceProps {
	register: Register;
	/** Outline's type and colors on the ground of the page around it, for text that is not on paper. */
	plain?: boolean;
}

export function Surface({ register, plain, children }: SurfaceProps & { children: ReactNode }) {
	return (
		<div className={cn(styles.surface, plain === true && styles.plain)} data-register={register}>
			{children}
		</div>
	);
}
