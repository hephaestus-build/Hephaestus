import { cn } from "cn";
import { CheckIcon, MinusIcon } from "lucide-react";
import { icon } from "@/integrations/slack/foundations/metrics";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function CheckMark({
	checked,
	kind = "checkbox",
}: {
	checked: boolean | "mixed";
	kind?: "checkbox" | "radio";
}) {
	return (
		<span className={b.check} data-kind={kind} data-state={checked}>
			{checked === "mixed" && <MinusIcon size={icon.small} aria-hidden />}
			{checked === true && kind === "checkbox" && <CheckIcon size={icon.small} aria-hidden />}
		</span>
	);
}

export function Option({
	label,
	description,
	kind = "checkbox",
	checked = false,
}: {
	label: string;
	description?: string;
	kind?: "checkbox" | "radio";
	checked?: boolean | "mixed";
}) {
	return (
		<div className={cn(s.root, b.option)}>
			<CheckMark checked={checked} kind={kind} />
			<div>
				<span className="sr-only">
					{kind} {String(checked)}{" "}
				</span>
				{label}
				{description !== undefined && <div className={s.meta}>{description}</div>}
			</div>
		</div>
	);
}
