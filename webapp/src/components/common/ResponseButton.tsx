import type { ComponentProps } from "react";

import type { BadgeVariant } from "@/components/common/status-def";
import { ToggleGroupItem } from "@/components/ui/toggle-group";

export type ResponseTone = "positive" | "negative" | "neutral";

export function toneOf(variant: BadgeVariant): ResponseTone {
	switch (variant) {
		case "success": {
			return "positive";
		}
		case "destructive":
		case "warning": {
			return "negative";
		}
		case "default":
		case "outline":
		case "secondary": {
			return "neutral";
		}
	}
}

const PRESSED_TONE = {
	positive: "success",
	negative: "destructive",
	neutral: "neutral",
} as const satisfies Record<ResponseTone, ComponentProps<typeof ToggleGroupItem>["pressedTone"]>;

export interface ResponseButtonProps extends Omit<
	ComponentProps<typeof ToggleGroupItem>,
	"variant" | "pressedTone"
> {
	/** The tone that the response wears once the group's value holds it. */
	tone: ResponseTone;
	/**
	 * A response that should not compete with the action beside it: no border or ground at rest and
	 * muted until hovered, as `variant="quiet"` draws it. Pressed, it wears its tone all the same.
	 */
	quiet?: boolean;
}

/** One response of a `ToggleGroup`, whose value says which one the reader chose. */
export function ResponseButton({ tone, quiet = false, ...props }: ResponseButtonProps) {
	return (
		<ToggleGroupItem
			variant={quiet ? "quiet" : "button"}
			pressedTone={PRESSED_TONE[tone]}
			{...props}
		/>
	);
}
