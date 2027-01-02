import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function Counter({ count }: { count: number }) {
	return <span className={cn(css.base, css.tag, parts.count)}>{formatNumber(count)}</span>;
}
