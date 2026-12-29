import { Badge } from "@/components/ui/badge";
import { useArtwork } from "@/integrations/registry";
import { capitalise } from "@/lib/text";
import type { WorkKind } from "./grammar";

/** Name a category in a filter or a practice guide. The chip has no action. */
export function WorkChip({ kind }: { kind: WorkKind }) {
	const Icon = useArtwork(kind.provider)?.kind?.(kind.key) ?? kind.icon;
	return (
		<Badge variant="outline" wrap>
			<Icon aria-hidden />
			<span className="wrap-anywhere">{capitalise(kind.name.many)}</span>
		</Badge>
	);
}
