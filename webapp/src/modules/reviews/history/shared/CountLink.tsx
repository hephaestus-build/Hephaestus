import type { ComponentProps } from "react";

import { cn } from "cn";
import { type StatusDef, statusToneClass } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";

import { ReviewListLink } from "./ReviewListLink";

/** One count of a review in the icon and tone of what it counts, opening the list at exactly those. */
export function CountLink({
	workspaceSlug,
	def,
	text,
	destination,
}: {
	workspaceSlug: string;
	def: StatusDef;
	text: string;
	destination: ComponentProps<typeof ReviewListLink>["destination"];
}) {
	const Icon = def.icon;
	return (
		<span className="inline-flex items-center gap-1 whitespace-nowrap">
			<Icon aria-hidden className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))} />
			<InlineLink
				tone="count"
				render={<ReviewListLink workspaceSlug={workspaceSlug} destination={destination} />}
			>
				{text}
			</InlineLink>
		</span>
	);
}
