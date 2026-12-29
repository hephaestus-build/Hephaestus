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

/** Resolve a documentation key for this release. Keep the link visible in muted help text. */
export function DocLink({ doc, className, children, ...props }: DocLinkProps) {
	return (
		<InlineLink {...props} href={docUrl(doc)} external tone="prose" className={className}>
			{children}
		</InlineLink>
	);
}
