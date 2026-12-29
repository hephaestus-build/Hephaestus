import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import v from "./Vote.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";
/** The result is public only after voting ends. */
export function Tally({ count }: { count: number }) {
	return (
		<strong className={cn(s.root, v.count)}>
			{formatNumber(count)} {count === 1 ? "vote" : "votes"}
		</strong>
	);
}
