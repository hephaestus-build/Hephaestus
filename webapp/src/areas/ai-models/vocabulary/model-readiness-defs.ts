import { CircleDollarSignIcon, CircleOffIcon, GaugeIcon, LockIcon, UnplugIcon } from "lucide-react";

import type { LlmModel } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** Whether a registered model can run now, or the first reason it cannot. The server decides it for both consoles. */
export type ModelReadiness = LlmModel["readiness"];

/**
 * Why a model, or the provider it runs on, cannot be used now. A model that can run is the normal
 * case and draws no badge.
 */
export type ModelNotReady = Exclude<ModelReadiness, "READY">;

export const MODEL_READINESS_DEFS: StatusDefs<ModelNotReady> = {
	OFF: {
		label: "Off",
		icon: CircleOffIcon,
		badgeVariant: "secondary",
		description: "This model is off. Turn it on to allow new requests.",
	},
	CONNECTION_OFF: {
		label: "Provider off",
		icon: UnplugIcon,
		badgeVariant: "secondary",
		description: "The provider is off. This model can’t accept new requests.",
	},
	PRICE_MISSING: {
		label: "Price missing",
		icon: CircleDollarSignIcon,
		badgeVariant: "warning",
		description: "It can’t be turned on until it has a price or is marked as having no cost.",
	},
	LIMITS_MISSING: {
		label: "Limits missing",
		icon: GaugeIcon,
		badgeVariant: "warning",
		description:
			"Calls are blocked until the output limit is known. Set Max output tokens or Context window, or test the connection.",
	},
	NO_WORKSPACE_ACCESS: {
		label: "No workspace access",
		icon: LockIcon,
		badgeVariant: "warning",
		description: "It’s shared with no workspace, so none can pick it.",
	},
};
