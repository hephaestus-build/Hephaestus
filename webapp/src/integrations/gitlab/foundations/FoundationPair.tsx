import { cn } from "cn";
import type { ReactNode } from "react";
import css from "./Colors.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

export function FoundationPair({ children }: { children: ReactNode }) {
	return (
		<div className={docs.pair}>
			{["light", "dark"].map((theme) => (
				<div key={theme} className={theme}>
					<div className={cn(css.base, docs.surface)}>{children}</div>
				</div>
			))}
		</div>
	);
}
