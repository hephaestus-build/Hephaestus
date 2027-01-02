import { KeyRoundIcon, type LucideIcon } from "lucide-react";

import { MODEL_SCOPE_LABELS } from "@/areas/ai/models/model-scope-labels";
import { InstanceIcon } from "@/components/icons/concept-icons";
import { statusValues } from "@/components/patterns/status/status-def";

export type Purse = "SHARED" | "OWN_PROVIDER";

interface PurseDef {
	label: string;
	icon: LucideIcon;
	description: string;
}

export const PURSE_DEFS = {
	SHARED: {
		label: MODEL_SCOPE_LABELS.SHARED,
		icon: InstanceIcon,
		description: "Set by an organization admin",
	},
	OWN_PROVIDER: {
		label: MODEL_SCOPE_LABELS.WORKSPACE,
		icon: KeyRoundIcon,
		description: "Billed to you by your provider",
	},
} satisfies Record<Purse, PurseDef>;

export const PURSES = statusValues(PURSE_DEFS);
