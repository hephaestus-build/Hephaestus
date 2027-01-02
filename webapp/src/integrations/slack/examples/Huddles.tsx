import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Button } from "@/integrations/slack/components/Button";
import { Huddle } from "@/integrations/slack/foundations/glyphs";
import { HuddleRow, type HuddleRecord } from "./HuddleRow";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function Huddles({
	records,
	view = "All",
	register = "native",
}: {
	records: readonly HuddleRecord[];
	view?: "All" | "Missed";
	register?: Register;
}) {
	const visible = view === "All" ? records : records.filter((record) => record.missed === true);
	return (
		<div className={cn(s.root, s.surface, v.panel)} data-register={register}>
			<div className={s.row}>
				<Huddle />
				<strong className={cn(s.heading, s.grow)}>Huddles</strong>
				<Button label="New Huddle" variant="primary" />
			</div>
			<div className={v.tabs}>
				<span data-active={view === "All"}>All</span>
				<span data-active={view === "Missed"}>Missed</span>
			</div>
			<div className={s.row}>
				{["In", "Date", "With", "Has"].map((label) => (
					<Button label={label} key={label} />
				))}
			</div>
			{visible.length > 0 ? (
				<div>
					{visible.map((record, index) => (
						<HuddleRow key={index} record={record} />
					))}
				</div>
			) : (
				<div className={s.meta}>No huddles</div>
			)}
		</div>
	);
}
