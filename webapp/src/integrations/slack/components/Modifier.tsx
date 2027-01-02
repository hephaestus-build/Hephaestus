import { cn } from "cn";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface QueryFilter {
	field: "in" | "from" | "has" | "before" | "after" | "during" | "is" | "with";
	value: string;
}
export function Modifier({ filter }: { filter: QueryFilter }) {
	return (
		<bdi className={cn(s.root, b.modifier)}>
			{filter.field}:{filter.value}
		</bdi>
	);
}
