import { cn } from "cn";
import type { ComponentProps } from "react";
import type { Glyph } from "@/integrations/define-integration";
import icon from "@/integrations/figma/foundations/figma.svg";
import s from "@/integrations/figma/foundations/tokens.module.css";

/**
 * Figma, Inc. supplies figma.svg and both wordmark SVGs in Figma Brand Assets.
 * The Figma trademark guidelines govern their use. https://www.figma.com/using-the-figma-brand/
 * The square viewport trims the artboard margin. It preserves the mark's aspect ratio.
 */
export function Mark({
	size = 16,
	className,
	"aria-hidden": hidden = false,
}: ComponentProps<Glyph>) {
	return (
		<svg
			viewBox="192 320 640 640"
			width={size}
			height={size}
			className={cn(s.scheme, s.mark, className)}
			role={hidden ? undefined : "img"}
			aria-label={hidden ? undefined : "Figma"}
			aria-hidden={hidden}
		>
			<image href={icon} width="1024" height="1280" />
		</svg>
	);
}
