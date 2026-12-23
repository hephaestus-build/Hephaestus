import { cn } from "cn";
import { type ReactNode, useRef } from "react";

import { useGaze } from "./use-gaze";
import styles from "./Hephaestus.module.css";

export type HephaestusMood = "calm" | "glad" | "curious" | "thinking" | "quiet";

const EYES: Record<HephaestusMood, ReactNode> = {
	calm: <path d="M8.6 13.4h.8M14.6 13.4h.8" />,
	thinking: <path d="M8.6 13.4h.8M14.6 13.4h.8" />,
	curious: <path strokeWidth={2.7} d="M9 13.3h.01M15 13.3h.01" />,
	glad: (
		<path strokeWidth={1.7} d="M7.8 13.9c.5-1.3 1.9-1.3 2.4 0M13.8 13.9c.5-1.3 1.9-1.3 2.4 0" />
	),
	quiet: <path strokeWidth={1.7} d="M7.9 13c.5.9 1.7.9 2.2 0M13.9 13c.5.9 1.7.9 2.2 0" />,
};

const MOUTH: Record<HephaestusMood, ReactNode> = {
	calm: <path d="M9.7 16.6c1.1 1.1 3.5 1.1 4.6 0" />,
	thinking: <path d="M10.4 16.9h2.2" />,
	curious: <path d="M10.7 16.9c.6.4 2 .4 2.6 0" />,
	glad: <path className={styles.laugh} d="M9.6 16.1h4.8c0 3-4.8 3-4.8 0z" />,
	quiet: <path strokeWidth={1.7} d="M10.4 16.7c.7.5 2.5.5 3.2 0" />,
};

export interface HephaestusProps {
	mood?: HephaestusMood;
	/** The side of what Hephaestus speaks about. */
	looks?: "left" | "right" | "down";
	/** The bulb is lit: Hephaestus brings light, or an idea. */
	lit?: boolean;
	/** The shadow under it, where it stands free. */
	stands?: boolean;
	/** Hephaestus looks where the pointer is. */
	follows?: boolean;
	className?: string;
}

/**
 * Hephaestus in person: the face of the brand mark (`webapp/brand/hephaestus-mark.svg`), large
 * enough to have an expression. It is a picture: what it says stands beside it as text.
 */
export function Hephaestus({
	mood = "calm",
	looks,
	lit = false,
	stands = true,
	follows = false,
	className,
}: HephaestusProps) {
	const figure = useRef<HTMLSpanElement>(null);
	useGaze(figure, follows);
	return (
		<span
			ref={figure}
			className={cn(styles.figure, className)}
			data-mood={mood}
			data-looks={looks}
			data-lit={lit ? "" : undefined}
		>
			<svg
				viewBox="0 0 24 25"
				aria-hidden="true"
				fill="none"
				stroke="currentColor"
				strokeWidth={2}
				strokeLinecap="round"
				strokeLinejoin="round"
			>
				{stands && <ellipse className={styles.ground} cx="12" cy="23.7" rx="5.5" ry="1" />}
				<g className={styles.body}>
					<g className={styles.antenna}>
						<path d="M12 7.2V3.6" />
						<circle className={styles.bulb} cx="12" cy="2.8" r="1" fill="currentColor" />
					</g>
					<path d="M2 14h2M20 14h2" />
					<rect className={styles.head} x="4" y="8" width="16" height="12" rx="3" />
					<g className={styles.gaze}>
						{/* A new mood arrives through a blink: the key plays the opening of the eyes again. */}
						<g key={mood} className={styles.eyes}>
							{EYES[mood]}
						</g>
						{MOUTH[mood]}
						<path className={styles.blush} d="M6.7 15.7h.4M16.9 15.7h.4" />
					</g>
				</g>
			</svg>
		</span>
	);
}

export function HephaestusHand({
	side,
	className,
}: {
	side: "left" | "right";
	className?: string;
}) {
	return (
		<span className={cn(styles.hand, className)} data-hand={side}>
			<svg viewBox="0 0 6 7" fill="currentColor" aria-hidden="true">
				<rect x="0.6" y="0.4" width="4.8" height="6.2" rx="2.3" />
				<path className={styles.fingers} d="M2.3 4.3v1.6M3.7 4.3v1.6" />
			</svg>
		</span>
	);
}

/** Hephaestus behind something, with its hands on the edge: it holds up what it speaks about. */
export function HephaestusHolds({
	children,
	className,
	...figure
}: Omit<HephaestusProps, "stands"> & { children: ReactNode }) {
	return (
		<div className={cn(styles.holds, className)}>
			<Hephaestus {...figure} stands={false} />
			{children}
			<HephaestusHand side="left" />
			<HephaestusHand side="right" />
		</div>
	);
}
