import { cn } from "cn";

import { HephaestusMark } from "./HephaestusMark";

/**
 * The product name uses a subset of Funnel Display with only these letters. The box has the width of
 * that face from the start, so what stands beside the name does not move when the font arrives.
 * Without `geometricPrecision`, Linux rounds each letter to whole pixels and the name outgrows the box.
 */
export function HephaestusWordmark({ className }: { className?: string }) {
	return (
		<span
			className={cn(
				"inline-block w-[5.51em] font-wordmark font-semibold tracking-tight whitespace-nowrap [text-rendering:geometricPrecision]",
				className,
			)}
		>
			Hephaestus
		</span>
	);
}

export interface HephaestusLogoProps {
	className?: string;
	markClassName?: string;
	wordmarkClassName?: string;
}

/**
 * The product lockup: the mark beside the wordmark.
 *
 * **Use it** where a page stands outside the sidebar and must say whose it is: the public header, sign-in, consent and an approval page.
 * **Not for** a place that already has the product name beside it: use `HephaestusMark`.
 *
 * `HephaestusWordmark` is the name alone, for a heading that sets the mark itself.
 */
export function HephaestusLogo({
	className,
	markClassName,
	wordmarkClassName,
}: HephaestusLogoProps) {
	return (
		<span className={cn("inline-flex items-center gap-2", className)}>
			<HephaestusMark size={32} className={markClassName} />
			<HephaestusWordmark className={wordmarkClassName} />
		</span>
	);
}
