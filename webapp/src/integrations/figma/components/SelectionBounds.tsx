import { cn } from "cn";
import type { ReactNode } from "react";
import p from "@/integrations/figma/examples/Workshop.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";
/** The handles and ports keep their screen size at any board scale. */
export function SelectionBounds({ children }: { children: ReactNode }) {
	return (
		<div className={cn(s.root, p.bounds)}>
			<div className={p.outline}>{children}</div>
			<div aria-hidden className={p.handles}>
				<i />
				<i />
				<i />
				<i />
			</div>
			<div aria-hidden className={p.ports}>
				<i />
				<i />
				<i />
				<i />
			</div>
		</div>
	);
}
