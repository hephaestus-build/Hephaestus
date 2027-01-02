import { useNavigate } from "@tanstack/react-router";
import type { ReactNode } from "react";

import type { WorkLinkTarget } from "@/api/types.gen";
import { DesignLink } from "@/integrations/figma/components/DesignLink";
import { hasText } from "@/lib/text";
import { useWorkLinkTarget } from "@/modules/context/queries/item/use-work-link-target";

/** The address of the frame in Work. A target without a frame or its version opens nothing. */
function frameOf({ kind, partType, partKey, version }: WorkLinkTarget) {
	return kind === "figma.file" && partType === "node" && hasText(partKey) && hasText(version)
		? `frame:${partKey}@${version}`
		: undefined;
}

export function DesignLinkContainer({
	workspaceSlug,
	href,
	url,
	children,
}: {
	workspaceSlug: string;
	href: string;
	url: string;
	children: ReactNode;
}) {
	const navigate = useNavigate();
	const target = useWorkLinkTarget(workspaceSlug, url);
	return (
		<DesignLink
			href={href}
			pending={target.isPending}
			unavailable={target.isError || (target.isSuccess && frameOf(target.data) === undefined)}
			onOpen={() =>
				target.mutate(undefined, {
					onSuccess: (found) => {
						const hash = frameOf(found);
						if (hash === undefined) {
							return;
						}
						void navigate({
							to: "/w/$workspaceSlug/work/items/$itemId",
							params: { workspaceSlug, itemId: found.itemId },
							search: { type: found.kind },
							hash,
						});
					},
				})
			}
		>
			{children}
		</DesignLink>
	);
}
