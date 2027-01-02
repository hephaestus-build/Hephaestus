import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface Reading {
	stop: string;
	before: number;
	after: number;
}
export function StopTable({ rows }: { rows: readonly Reading[] }) {
	return (
		<table className={cn(s.root, b.table)}>
			<caption>Saved stop order</caption>
			<thead>
				<tr>
					<th scope="col">Stop</th>
					<th scope="col">Saved</th>
					<th scope="col">Reloaded</th>
				</tr>
			</thead>
			<tbody>
				{rows.map((row) => (
					<tr key={row.stop}>
						<th scope="row">{row.stop}</th>
						<td>{formatNumber(row.before)}</td>
						<td>{formatNumber(row.after)}</td>
					</tr>
				))}
			</tbody>
		</table>
	);
}
