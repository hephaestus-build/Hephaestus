import { cn } from "cn";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function Code({ text }: { text: string }) {
	return (
		<code dir="ltr" className={cn(css.base, css.code, parts.code)}>
			{text}
		</code>
	);
}
