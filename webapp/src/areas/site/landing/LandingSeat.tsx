import { cn } from "cn";
import type { ReactNode } from "react";

import styles from "./LandingSeat.module.css";

interface LandingSeatProps {
	/** Somebody sits here, or is meant to. */
	taken?: boolean;
	/** The one seat that nobody has yet. */
	free?: boolean;
	className?: string;
	/** Who sits on it. */
	children?: ReactNode;
}

/** A theater seat, seen from the stage. A picture only. */
export function LandingSeat({ taken, free, className, children }: LandingSeatProps) {
	return (
		<span
			className={cn(styles.seat, children !== undefined && styles.sits, className)}
			data-taken={taken === true ? "" : undefined}
			data-free={free === true ? "" : undefined}
		>
			<svg viewBox="0 0 60 66" aria-hidden="true">
				<path d="M15 56v7M45 56v7" />
				<path d="M11 46V17C11 8 16 3 25 3h10c9 0 14 5 14 14v29z" />
				<rect x="9" y="42" width="42" height="13" rx="5" />
				<rect x="2" y="30" width="9" height="26" rx="4.5" />
				<rect x="49" y="30" width="9" height="26" rx="4.5" />
			</svg>
			{children}
		</span>
	);
}

/** Seats side by side, with the middle of the row in the middle of the page. */
export function LandingSeatRow({
	className,
	children,
}: {
	className?: string;
	children: ReactNode;
}) {
	return <div className={cn(styles.row, className)}>{children}</div>;
}
