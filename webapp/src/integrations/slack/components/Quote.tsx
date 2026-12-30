import { cn } from "cn";
import type { ReactNode } from "react";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function Quote({ children }: { children: ReactNode }) {
	return (
		<blockquote className={cn(s.root, s.quote)} dir="auto">
			{children}
		</blockquote>
	);
}
