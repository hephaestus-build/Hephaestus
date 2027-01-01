import type * as React from "react";

import { Badge } from "@/components/ui/badge";

import type { StatusDef } from "./status-def";

interface StatusBadgeOwnProps {
	def: StatusDef;
}

export type StatusBadgeProps = StatusBadgeOwnProps &
	Omit<React.ComponentProps<typeof Badge>, "variant" | keyof StatusBadgeOwnProps>;

/**
 * The badge of a status: the words, the tone and the icon of one entry in a status registry.
 *
 * **Use it** for each value of an enum that a screen shows. Pass the whole entry as `def`.
 * **Not for** a label that is not a status, such as a count or a tag: use `Badge`. Not for an icon alone with its sentence behind it: use `StatusIcon`.
 *
 * The icon is required, so a reader who cannot tell the tones apart still tells the states apart. A long
 * label is cut with an ellipsis. With `wrap`, it takes a second line instead. A value that this build
 * does not know uses `definitionFor`, which gives a neutral "unknown" entry.
 */
export function StatusBadge({ def, wrap = false, ...props }: StatusBadgeProps) {
	const { icon: Icon, label, badgeVariant } = def;
	return (
		<Badge variant={badgeVariant} wrap={wrap} {...props}>
			<Icon aria-hidden />
			<span className={wrap === true ? "min-w-0" : "truncate"}>{label}</span>
		</Badge>
	);
}
