import type { ComponentProps, ReactNode } from "react";

import { InlineLink } from "@/components/ui/inline-link";
import type { DocKey } from "@/lib/doc-targets";
import { docUrl } from "@/lib/docs-url";

export interface DocLinkProps extends Omit<
	ComponentProps<"a">,
	"href" | "target" | "rel" | "aria-label" | "onClick" | "children"
> {
	/** The page or section to open, by its name in `@/lib/doc-targets`. */
	doc: DocKey;
	/** Words that name what the reader finds there, such as "Connect Slack". Never "Learn more" alone. */
	children: ReactNode;
}

/**
 * A link to a page of the Hephaestus docs, for the release that is installed.
 *
 * **Use it** for a step outside Hephaestus, a concept that an empty state needs, or the fix for an error. Use at most one in a section or a state.
 * **Not for** a destination in the app or another site: use `InlineLink`. Not in the app chrome, on each settings row, or on a member's feedback.
 *
 * It takes an entry of `@/lib/doc-targets`, never an address. It opens a new tab, shows the outbound icon
 * and says "(opens in a new tab)" to a screen reader. It is underlined at rest, because it stands in muted text.
 * The words name what the reader finds there, never "Learn more".
 */
export function DocLink({ doc, className, children, ...props }: DocLinkProps) {
	return (
		<InlineLink {...props} href={docUrl(doc)} external tone="prose" className={className}>
			{children}
		</InlineLink>
	);
}
