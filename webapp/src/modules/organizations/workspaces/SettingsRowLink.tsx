import { ChevronRight } from "lucide-react";
import type { ReactElement } from "react";

import { InlineLink } from "@/components/ui/inline-link";

/** The link at the end of a settings row to the page that changes what the row says. */
export function SettingsRowLink({ link, children }: { link: ReactElement; children: string }) {
	return (
		<InlineLink render={link} tone="action" size="sm" className="group/row-link min-h-6">
			{children}
			<ChevronRight
				className="size-3.5 shrink-0 motion-safe:transition-transform motion-safe:duration-150 motion-safe:ease-out motion-safe:group-hover/row-link:translate-x-0.5 rtl:rotate-180 rtl:motion-safe:group-hover/row-link:-translate-x-0.5"
				aria-hidden
			/>
		</InlineLink>
	);
}
