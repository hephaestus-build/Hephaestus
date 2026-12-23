import { cn } from "cn";
import type { ReactNode } from "react";

import styles from "./LandingScene.module.css";

/**
 * Hephaestus in person: the face of the brand mark (`webapp/brand/hephaestus-mark.svg`), large enough
 * to have an expression. The eyes, the smile and the blush are parts, so the scene can move them:
 * Hephaestus looks at the card that the pointer is on, and is glad about a strength.
 */
function HephaestusFace() {
	return (
		<svg
			viewBox="0 0 24 25"
			fill="none"
			stroke="currentColor"
			strokeWidth={2}
			strokeLinecap="round"
			strokeLinejoin="round"
			aria-hidden="true"
		>
			<ellipse className={styles.ground} cx="12" cy="23.7" rx="5.5" ry="1" />
			<g className={styles.body}>
				<path d="M12 7.2V3.6" />
				<circle cx="12" cy="2.8" r="1" fill="currentColor" />
				<path d="M2 14h2M20 14h2" />
				<rect className={styles.head} x="4" y="8" width="16" height="12" rx="3" />
				<g className={styles.gaze}>
					<path className={styles.eyes} d="M8.6 13.4h.8M14.6 13.4h.8" />
					<path className={styles.smile} d="M9.7 16.6c1.1 1.1 3.5 1.1 4.6 0" />
					<path className={styles.gladSmile} d="M9.3 16.1c.9 2 4.5 2 5.4 0" />
					<path className={styles.blush} d="M6.7 15.6h.4M16.9 15.6h.4" />
				</g>
			</g>
		</svg>
	);
}

interface HephaestusSpeaksProps {
	children: ReactNode;
	className?: string;
}

/** Hephaestus and its bubble, in one element so that they stay together at every width. */
export function HephaestusSpeaks({ children, className }: HephaestusSpeaksProps) {
	return (
		<div className={cn(styles.speaks, className)}>
			<span className={styles.figure}>
				<HephaestusFace />
			</span>
			<div className={styles.bubble}>
				<p className="sr-only">Hephaestus says:</p>
				{children}
			</div>
		</div>
	);
}
