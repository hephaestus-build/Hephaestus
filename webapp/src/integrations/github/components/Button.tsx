import { cn } from "cn";
import { CollapsibleTrigger } from "@/components/ui/collapsible";
import { Tooltip, TooltipTrigger, TooltipContent } from "@/components/ui/tooltip";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { metrics } from "@/integrations/github/foundations/metrics";
import { Spinner } from "./Spinner";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

type Action =
	| { disclosure: true; onPress?: never; loading?: never; disabled?: never }
	| { disclosure?: false; disabled: true; onPress?: never; loading?: never }
	| { disclosure?: false; loading: string; onPress?: never; disabled?: never }
	| { disclosure?: false; onPress: () => void; disabled?: false; loading?: never };
type ButtonProps = Action & {
	label: string;
	variant?: "default" | "primary" | "danger" | "invisible" | "outline";
	size?: "small" | "medium" | "large";
} & ({ icon: Glyph; iconOnly: true } | { icon?: Glyph; iconOnly?: false });
/** Use for real local actions. A read-only message must not present a simulated GitHub action. */
export function Button({
	label,
	variant = "default",
	size = "medium",
	icon: Icon,
	iconOnly,
	disabled,
	loading,
	onPress,
	disclosure,
}: ButtonProps) {
	const button = (
		<button
			type="button"
			className={cn(s.base, p.button)}
			data-variant={variant}
			data-size={size}
			data-icon={iconOnly === true || undefined}
			aria-busy={loading !== undefined || undefined}
			aria-label={loading ?? (iconOnly === true ? label : undefined)}
			disabled={disabled === true || loading !== undefined}
			onClick={onPress}
		>
			<span className={s.line}>
				{Icon && <Icon aria-hidden size={metrics.icon} />}
				{iconOnly !== true && <bdi>{label}</bdi>}
			</span>
			{loading !== undefined && <Spinner size="small" label={loading} />}
		</button>
	);
	const control = disclosure === true ? <CollapsibleTrigger render={button} /> : button;
	if (iconOnly !== true) {
		return control;
	}
	return (
		<Tooltip type="label">
			<TooltipTrigger render={control} />
			<TooltipContent>{loading ?? label}</TooltipContent>
		</Tooltip>
	);
}
