import { ChevronRightIcon } from "lucide-react";
import type { ReactElement } from "react";
import type { VisibleReference } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";

export interface WorkLink {
	label: string;
	reference: VisibleReference;
	link: ReactElement;
}

/** Each label describes the link from the current item to the one in this row. */
export function LinkedWork({ links, level = 2 }: { links: readonly WorkLink[]; level?: 2 | 3 }) {
	if (links.length === 0) {
		return null;
	}
	return (
		<Section data-agent-hidden title="Linked work" level={level}>
			<ItemScope items={links.map(({ reference }) => reference)}>
				<ul className="@container/links divide-y border-y text-sm">
					{links.map(({ label, reference, link }) => (
						<li key={label + refKey(reference)}>
							<InlineLink render={link} className="block" size="sm">
								<span className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-2 gap-y-0.5 py-2 hover:bg-muted/50 @sm/links:grid-cols-[7rem_minmax(0,1fr)_auto]">
									<span className="col-span-full text-xs text-muted-foreground @sm/links:col-span-1">
										{label} {reference.noun.one}
									</span>
									<ItemReference to={reference} level="named" interactive={false} />
									<ChevronRightIcon
										aria-hidden
										className="size-4 text-muted-foreground rtl:rotate-180"
									/>
								</span>
							</InlineLink>
						</li>
					))}
				</ul>
			</ItemScope>
		</Section>
	);
}
