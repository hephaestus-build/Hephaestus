import { CircleCheckIcon, FileQuestionIcon, HandIcon, MoveRightIcon } from "lucide-react";

import type { ProviderChangesState } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** Whether Hephaestus changes webhooks and tokens at the providers, and why not. */
export const PROVIDER_CHANGES_STATE_DEFS = {
	ALLOWED: {
		label: "Changes are on",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The data belongs to this address.",
	},
	ADDRESS_CHANGED: {
		label: "New address",
		icon: MoveRightIcon,
		badgeVariant: "warning",
		description: "The data belongs to another address, so webhooks and tokens stay as they are.",
	},
	ADDRESS_UNKNOWN: {
		label: "No address stored",
		icon: FileQuestionIcon,
		badgeVariant: "warning",
		description:
			"Hephaestus reads its webhooks to find the address that the data belongs to. Until then, webhooks and tokens stay as they are. If this still shows after 10 minutes, confirm the address.",
	},
	HELD: {
		label: "Changes are held",
		icon: HandIcon,
		badgeVariant: "warning",
		description: "A restore or an instance admin stopped changes to webhooks and tokens.",
	},
} satisfies StatusDefs<ProviderChangesState>;
