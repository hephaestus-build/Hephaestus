import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function Code({ text }: { text: string }) {
	return (
		<code dir="ltr" className={cn(s.base, p.inlineCode)}>
			{text}
		</code>
	);
}
