import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

import { type FactText, factsOf } from "./text-facts";

/** What a text says outside its name, summary and page: when it is done, how long it takes, where its words are. */
export function EntryFacts({ text }: { text: FactText }) {
	// The page itself says that it is a page.
	const facts = factsOf(text.source === "PAGE" ? { ...text, source: null } : text);
	return (
		facts.length > 0 && (
			<DescriptionList variant="compact">
				{facts.map(({ label, value }) => (
					<DescriptionListRow key={label} label={label}>
						{value}
					</DescriptionListRow>
				))}
			</DescriptionList>
		)
	);
}
