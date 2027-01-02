import { cn } from "cn";
import type { ReactNode } from "react";
import g from "./Foundations.module.css";
import s from "./tokens.module.css";

export function Examples({ children }: { children: ReactNode }) {
	return (
		<div className={g.pair}>
			{["light", "dark"].map((theme) => (
				<div className={theme} key={theme}>
					<div className={cn(s.root, g.stage)}>
						<strong className={g.mode}>{theme === "light" ? "Light" : "Dark"}</strong>
						{children}
					</div>
				</div>
			))}
		</div>
	);
}
