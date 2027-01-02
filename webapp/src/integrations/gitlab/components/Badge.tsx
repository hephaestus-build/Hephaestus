import { cn } from "cn";
import type { NativeState, Register } from "@/domain/integrations/contract/define-integration";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function Badge({
	value,
	register,
	textOnly = false,
}: {
	value: NativeState;
	register: Register;
	textOnly?: boolean;
}) {
	const Icon = value.icon;
	return (
		<span className={cn(css.base, css.badge, value.ink, register === "compact" && css.inline)}>
			{(!textOnly || register === "compact") && <Icon size={glSize.icon} aria-hidden />}
			{value.label}
		</span>
	);
}
