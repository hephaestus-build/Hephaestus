import { formatNumber } from "@/lib/numbers";
import { Badge } from "./Badge";

export function Counter({ count, label }: { count: number; label: string }) {
	if (count <= 0) {
		return null;
	}
	return (
		<Badge>
			<span className="sr-only">{label} </span>
			{formatNumber(count)}
		</Badge>
	);
}
