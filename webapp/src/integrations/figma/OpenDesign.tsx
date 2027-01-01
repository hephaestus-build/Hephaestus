import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { resolveWorkLinkOptions } from "@/api/@tanstack/react-query.gen";
import { DesignLink } from "@/integrations/figma/components/DesignLink";
import { designAddress } from "@/integrations/figma/selection";

export function designLink(workspaceSlug: string, href: string, label: ReactNode) {
	const url = designAddress(href);
	if (url === undefined) {
		return;
	}
	return (
		<OpenDesign key={url} workspaceSlug={workspaceSlug} href={href} url={url}>
			{label}
		</OpenDesign>
	);
}

function OpenDesign({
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
	const client = useQueryClient();
	const navigate = useNavigate();
	const resolve = useMutation({
		mutationFn: async () => {
			const target = await client.query({
				...resolveWorkLinkOptions({ path: { workspaceSlug }, query: { url } }),
				gcTime: 0,
				staleTime: 0,
				retry: false,
			});
			if (
				target.kind !== "figma.file" ||
				target.part !== "frame" ||
				target.place === undefined ||
				target.place.length === 0 ||
				target.version === undefined ||
				target.version.length === 0
			) {
				throw new Error("Missing frame");
			}
			return { ...target, place: target.place, version: target.version };
		},
	});
	return (
		<DesignLink
			href={href}
			pending={resolve.isPending}
			unavailable={resolve.isError}
			onOpen={() =>
				resolve.mutate(undefined, {
					onSuccess: (target) => {
						void navigate({
							to: "/w/$workspaceSlug/work/items/$itemId",
							params: { workspaceSlug, itemId: target.itemId },
							search: { type: target.kind },
							hash: `frame:${target.place}@${target.version}`,
						});
					},
				})
			}
		>
			{children}
		</DesignLink>
	);
}
