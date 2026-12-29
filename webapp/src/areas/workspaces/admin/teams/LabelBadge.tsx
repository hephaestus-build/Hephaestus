import { cn } from "cn";
import type { LabelInfo } from "@/api/types.gen";
import { Badge } from "@/components/ui/badge";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

interface LabelBadgeProps extends React.ComponentPropsWithoutRef<typeof Badge> {
	label: Pick<LabelInfo, "reference" | "color">;
}

const HEX_COLOR = /^[0-9a-f]{6}$/iu;

function relativeLuminance(hex: string): number {
	const linearise = (offset: number) => {
		const channel = Number.parseInt(hex.slice(offset, offset + 2), 16) / 255;
		return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
	};
	return linearise(0) * 0.2126 + linearise(2) * 0.7152 + linearise(4) * 0.0722;
}

function labelPaint(color?: string): { label: string; foreground: string } | undefined {
	const hex = color?.replace(/^#/u, "");
	if (!hasText(hex) || !HEX_COLOR.test(hex)) {
		return undefined;
	}

	const luminance = relativeLuminance(hex);
	const foreground = (luminance + 0.05) / 0.05 >= 1.05 / (luminance + 0.05) ? "#000" : "#fff";
	return { label: `#${hex}`, foreground };
}

export function LabelBadge({ label, className, style, ...props }: LabelBadgeProps) {
	const paint = isAvailableReference(label.reference) ? labelPaint(label.color) : undefined;
	const labelStyle = {
		...style,
		"--label": paint?.label,
		"--label-foreground": paint?.foreground,
	} satisfies React.CSSProperties & Record<"--label" | "--label-foreground", string | undefined>;
	return (
		<Badge
			variant={paint ? "label" : "outline"}
			className={cn("max-w-full", className)}
			style={labelStyle}
			{...props}
		>
			<span className="truncate">
				<ItemReference to={label.reference} level="named" interactive={false} />
			</span>
		</Badge>
	);
}
