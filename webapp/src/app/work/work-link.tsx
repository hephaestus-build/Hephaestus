import { lazy, type ReactNode, Suspense } from "react";

import { designAddress } from "@/integrations/figma/selection";

const DesignLink = lazy(async () => {
	const link = await import("./DesignLinkContainer");
	return { default: link.DesignLinkContainer };
});

/** A link in a text that Work can open itself. Every other link stays a link to its tool. */
export function workLink(workspaceSlug: string, href: string, label: ReactNode) {
	const url = designAddress(href);
	if (url === undefined) {
		return null;
	}
	return (
		<Suspense key={url} fallback={label}>
			<DesignLink workspaceSlug={workspaceSlug} href={href} url={url}>
				{label}
			</DesignLink>
		</Suspense>
	);
}
