import { KeyRoundIcon, type LucideIcon } from "lucide-react";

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
		label: "Shared models",
		icon: InstanceIcon,
		description: "Set by an organization admin",
	},
	OWN_PROVIDER: {
		label: "Own provider",
		icon: KeyRoundIcon,
		description: "Billed to you by your provider",
	},
} satisfies Record<Purse, PurseDef>;

export const PURSES = statusValues(PURSE_DEFS);
