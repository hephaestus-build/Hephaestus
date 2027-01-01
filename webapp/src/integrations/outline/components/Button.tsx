import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { CaretDown } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface ButtonProps {
	label: string;
	tone?: "neutral" | "primary" | "danger";
	icon?: Glyph;
	disclosure?: boolean;
	disabled?: boolean;
	pending?: boolean;
	onPress?: () => void;
}
/** Use a callback for local actions. The read-only form illustrates an Outline command. */
export function Button({
	label,
	tone = "primary",
	icon: Icon,
	disclosure = false,
	disabled = false,
	pending = false,
	onPress,
}: ButtonProps) {
	const content = (
		<>
			{Icon && <Icon size={iconSize.regular} />}
			<span>{label}</span>
			{disclosure && <CaretDown size={iconSize.metadata} />}
		</>
	);
	const className = styles[tone];
	if (!onPress) {
		return (
			<span className={className} data-disabled={disabled || pending}>
				{content}
			</span>
		);
	}
	return (
		<button
			type="button"
			className={className}
			disabled={disabled}
			aria-busy={pending}
			aria-disabled={pending || disabled}
			onClick={pending ? undefined : onPress}
		>
			{content}
		</button>
	);
}
