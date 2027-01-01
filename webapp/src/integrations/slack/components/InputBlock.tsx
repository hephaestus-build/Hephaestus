import { cn } from "cn";
import { ChevronDownIcon, TriangleAlertIcon } from "lucide-react";
import { Meeting } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface InputSpec {
	label: string;
	value?: string;
	placeholder?: string;
	kind?: "plain" | "multiline" | "select" | "date";
	hint?: string;
	optional?: boolean;
}
export function InputBlock({
	label,
	value,
	placeholder,
	kind = "plain",
	hint,
	optional,
	issue,
}: InputSpec & { issue?: string }) {
	return (
		<div className={cn(s.root, b.field)}>
			<div>
				<b>{label}</b>
				{optional === true && <small> (optional)</small>}
			</div>
			<div data-invalid={issue !== undefined} className={b.fieldBox}>
				<div className={b.input} data-kind={kind}>
					<span className={cn(s.grow, value === undefined && s.meta)}>{value ?? placeholder}</span>
					{kind === "date" && <Meeting size={icon.heading} className={s.meta} />}
					{kind === "select" && <ChevronDownIcon size={icon.meta} aria-hidden />}
				</div>
				{issue !== undefined && (
					<div className={b.issue}>
						<TriangleAlertIcon size={icon.standard} className={s.red} aria-hidden />
						<span className="sr-only">Error </span>
						{issue}
					</div>
				)}
			</div>
			{hint !== undefined && <div className={s.meta}>{hint}</div>}
		</div>
	);
}
