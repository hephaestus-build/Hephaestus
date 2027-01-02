import { cn } from "cn";
import type { ReactNode } from "react";
import s from "./Colors.module.css";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

export function Pair({ children }: { children: ReactNode }) {
	return (
		<div className={d.compare}>
			{["light", "dark"].map((theme) => (
				<div key={theme} className={theme}>
					<div className={cn(s.root, s.surface, d.sample)}>{children}</div>
				</div>
			))}
		</div>
	);
}
