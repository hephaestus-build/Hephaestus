import { type ReactNode, useId } from "react";

import { SectionLabel } from "@/components/common/SectionLabel";

export interface LabelledBlockProps {
	label: string;
	/** `h3` inside a section that has its own heading, `h4` inside a record sheet's section. */
	as?: "h2" | "h3" | "h4";
	className?: string;
	children: ReactNode;
}

/** A block under its small label, named by it. */
export function LabelledBlock({ label, as = "h2", className, children }: LabelledBlockProps) {
	const id = useId();
	return (
		<section className={className} aria-labelledby={id}>
			<SectionLabel as={as} id={id}>
				{label}
			</SectionLabel>
			{children}
		</section>
	);
}
