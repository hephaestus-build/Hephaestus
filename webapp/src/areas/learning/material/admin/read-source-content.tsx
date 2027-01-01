import type { ReadSourceOption } from "@/api/types.gen";
import { evidenceSourceDef } from "@/domain/evidence/evidence-source-defs";
import { isKnownItemKind } from "@/domain/items/item-kinds";
import { WorkTypeLabel } from "@/domain/items/WorkTypeLabel";

export function readSourceContent({ source, label }: Pick<ReadSourceOption, "source" | "label">) {
	const { workKind } = evidenceSourceDef(source);
	return isKnownItemKind(workKind) ? <WorkTypeLabel itemKind={workKind} label={label} /> : label;
}
