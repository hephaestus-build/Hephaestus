import type { ReadSourceOption } from "@/api/types.gen";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { WorkTypeLabel } from "@/integrations/items/WorkTypeLabel";
import { isKnownItemKind } from "@/lib/item-kinds";

export function readSourceContent({ source, label }: Pick<ReadSourceOption, "source" | "label">) {
	const { workKind } = evidenceSourceDef(source);
	return isKnownItemKind(workKind) ? <WorkTypeLabel itemKind={workKind} label={label} /> : label;
}
