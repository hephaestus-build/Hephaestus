import { lazy, type ReactNode, Suspense } from "react";
import { designAddress } from "@/integrations/figma/selection";

const OpenDesign = lazy(async () => import("./items/file/OpenDesign"));

export function designLink(workspaceSlug: string, href: string, label: ReactNode) {
	const url = designAddress(href);
	if (url === undefined) {
		return;
	}
	return (
		<Suspense key={url} fallback={label}>
			<OpenDesign workspaceSlug={workspaceSlug} href={href} url={url}>
				{label}
			</OpenDesign>
		</Suspense>
	);
}
