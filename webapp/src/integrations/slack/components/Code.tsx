import { cn } from "cn";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function Code({ text, block = false }: { text: string; block?: boolean }) {
	if (block) {
		return (
			<pre dir="ltr" className={cn(s.root, s.block)}>
				{text}
			</pre>
		);
	}
	return (
		<code dir="ltr" className={cn(s.root, s.code)}>
			{text}
		</code>
	);
}
