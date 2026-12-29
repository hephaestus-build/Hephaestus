import type { ReactNode } from "react";

import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";

export interface AnswerUseDisclosureProps {
	subject: string;
	/** The groups of what the answer used, from rows. */
	children: ReactNode;
}

/**
 * The closed "What Hephaestus used" disclosure under an answer (ADR 0157 decision 8). Each kind of conversation fills
 * it from its own rows, so the private and the team conversation show one control.
 */
export function AnswerUseDisclosure({ subject, children }: AnswerUseDisclosureProps) {
	return (
		<Collapsible>
			<CollapsibleSummary aria-label={`What Hephaestus used (${subject})`}>
				What Hephaestus used
			</CollapsibleSummary>
			<CollapsibleContent>
				<div className="flex flex-col gap-3 py-1">{children}</div>
			</CollapsibleContent>
		</Collapsible>
	);
}

export function UseGroup({ title, items }: { title: string; items: readonly string[] }) {
	return (
		<section className="flex flex-col gap-1" aria-label={title}>
			<p className="font-medium text-foreground">{title}</p>
			<ul className="list-disc ps-5 text-muted-foreground">
				{items.map((item) => (
					// The server lists each kind of source once, so its words are unique in a group.
					<li key={item} className="break-words">
						{item}
					</li>
				))}
			</ul>
		</section>
	);
}
