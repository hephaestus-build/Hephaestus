import type { ItemParts } from "@/integrations/define-integration";

export const itemPageParts = {
	partLink: (anchor: string) => <a href={`#${encodeURI(anchor).replaceAll("#", "%23")}`} />,
} satisfies Pick<ItemParts, "partLink">;
