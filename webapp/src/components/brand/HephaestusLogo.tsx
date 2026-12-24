import { cn } from "cn";

import { HephaestusMark } from "./HephaestusMark";

export function HephaestusWordmark({ className }: { className?: string }) {
	return <span className={className}>Hephaestus</span>;
}

interface HephaestusLogoProps {
	className?: string;
	markClassName?: string;
	wordmarkClassName?: string;
}

export function HephaestusLogo({
	className,
	markClassName,
	wordmarkClassName,
}: HephaestusLogoProps) {
	return (
		<span className={cn("inline-flex items-center gap-2", className)}>
			<HephaestusMark size={32} className={markClassName} />
			<HephaestusWordmark className={cn("font-semibold tracking-tight", wordmarkClassName)} />
		</span>
	);
}
