import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function Counter({ value }: { value: number }) {
	return <span className={cn(s.root, s.counter)}>{formatNumber(value)}</span>;
}
