import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface LabelInfo {
	name: string;
	color?: string;
}

// LabelInfo.color is six hex digits with no leading hash.
export function labelColors(value = "") {
	if (!/^[a-f\d]{6}$/iu.test(value)) {
		return { background: "var(--gl-border)", foreground: "var(--gl-text)" };
	}
	const channel = (start: number) => {
		const v = Number.parseInt(value.slice(start, start + 2), 16) / 255;
		return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
	};
	const l = 0.2126 * channel(0) + 0.7152 * channel(2) + 0.0722 * channel(4);
	return { background: `#${value}`, foreground: l > 0.179 ? "#000" : "#fff" };
}

export function Label({ label, register }: { label: LabelInfo; register: Register }) {
	const { background, foreground } = labelColors(label.color);
	const split = label.name.lastIndexOf("::");
	const scoped = split > 0 && split < label.name.length - 2;
	return (
		<span
			className={cn(css.base, css.label, register === "compact" && css.smallLabel)}
			style={{ "--gl-label": background, "--gl-label-text": foreground }}
		>
			<bdi>{scoped ? label.name.slice(0, split) : label.name}</bdi>
			{scoped && (
				<bdi>
					<span className="sr-only">::</span>
					{label.name.slice(split + 2)}
				</bdi>
			)}
		</span>
	);
}
