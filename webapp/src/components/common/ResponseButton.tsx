import type { ComponentProps } from "react";

import type { BadgeVariant } from "@/components/common/status-def";
import { Button } from "@/components/ui/button";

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
} as const satisfies Record<ResponseTone, ComponentProps<typeof Button>["pressedTone"]>;

export interface ResponseButtonProps extends Omit<
	ComponentProps<typeof Button>,
	"variant" | "pressedTone" | "aria-pressed"
> {
	tone: ResponseTone;
	/** Whether this is the response the reader chose; a pressed button wears its tone. */
	pressed: boolean;
	/**
	 * A response that should not compete with the action beside it: no border or ground at rest and
	 * muted until hovered, as `variant="quiet"` draws it. Pressed, it wears its tone all the same.
	 */
	quiet?: boolean;
}

export function ResponseButton({ tone, pressed, quiet = false, ...props }: ResponseButtonProps) {
	return (
		<Button
			type="button"
			variant={quiet ? "quiet" : "outline"}
			aria-pressed={pressed}
			pressedTone={PRESSED_TONE[tone]}
			{...props}
		/>
	);
}
