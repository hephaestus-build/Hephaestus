import { cn } from "cn";
import type { ReactNode } from "react";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function Link({ href, children }: { href: string; children: ReactNode }) {
	return (
		<a className={cn(css.base, parts.link)} href={href} target="_top">
			{children}
		</a>
	);
}
