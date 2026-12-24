import { cn } from "cn";

import markUrl from "@/brand/hephaestus-mark.webp";
import styles from "./HephaestusMark.module.css";

/** Hephaestus's name as the mark carries it, where the mark stands for Hephaestus rather than beside the word. */
export const ASK_HEPHAESTUS_LABEL = "Ask Hephaestus";

interface HephaestusMarkProps {
	/** `working` moves twice and rests again. `quiet` waits for its turn. */
	state?: "rest" | "working" | "quiet";
	/** Width and height in pixels. A size class wins over it. */
	size?: number;
	/** The accessible name. Leave it out where the text beside the mark names Hephaestus. */
	label?: string;
	className?: string;
}

/**
 * Hephaestus, small: the one mark of the product, still, in the header, beside an answer and in the search of commands.
 * Do not use it in an admin table. `HephaestusFlame` is the large figure.
 */
export function HephaestusMark({
	state = "rest",
	size = 16,
	label = "",
	className,
}: HephaestusMarkProps) {
	return (
		<img
			className={cn("pointer-events-none shrink-0", styles.mark, className)}
			data-state={state}
			src={markUrl}
			width={size}
			height={size}
			alt={label}
		/>
	);
}
