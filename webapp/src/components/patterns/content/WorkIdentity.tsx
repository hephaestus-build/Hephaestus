import type { ItemRef } from "@/api/types.gen";
import {
	getProviderIcon,
	type PROVIDER_ICONS,
} from "@/components/icons/integration-provider-icons";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Badge } from "@/components/ui/badge";
import { itemKindIcon, itemName, type ItemProvider } from "@/lib/item-kinds";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { useWorkOptions } from "@/lib/work-provider-context";

const markColor: Record<keyof typeof PROVIDER_ICONS, string> = {
	GITHUB: "text-foreground",
	GITLAB: "text-group-orange-foreground",
	SLACK: "text-group-purple-foreground",
	OUTLINE: "text-group-blue-foreground",
	FIGMA: "text-group-teal-foreground",
};

/** Use beside a work reference or in a provider chooser. The caller owns navigation. */
export function ProviderIdentity({ provider }: { provider: ItemProvider }) {
	const Mark = getProviderIcon(provider);
	const color = definitionFor(markColor, provider.toUpperCase(), undefined);
	return (
		<Badge variant="secondary">
			<Mark className={color} aria-hidden />
			{getProviderLabel(provider, "Other provider")}
		</Badge>
	);
}

/** Put the work's title above this line. The provider determines the name of the work kind. */
export function WorkIdentity({ item }: { item: Pick<ItemRef, "kind" | "label" | "provider"> }) {
	const Kind = itemKindIcon(item.kind);
	const options = useWorkOptions();
	return (
		<span className="inline-flex max-w-full flex-wrap items-center gap-x-2 gap-y-1 align-middle">
			{item.provider !== undefined && <ProviderIdentity provider={item.provider} />}
			<span className="inline-flex min-w-0 items-center gap-1.5 whitespace-normal">
				<Kind className="size-3.5 shrink-0" aria-hidden />
				<span className="min-w-0 wrap-anywhere">{itemName(item, options)}</span>
			</span>
		</span>
	);
}
