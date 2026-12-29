import { cn } from "cn";
import type { ReactNode } from "react";
import { Spinner } from "./Spinner";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

type Props = {
	children: ReactNode;
	variant?: "default" | "confirm" | "danger";
	small?: boolean;
} & (
	| { disabled: true; onClick?: never; loading?: boolean }
	| { disabled?: false; loading?: false; onClick: () => void }
);
/** Use for local actions. A read-only excerpt never offers GitLab actions. */
export function Button({
	variant = "default",
	small,
	loading,
	disabled,
	children,
	onClick,
}: Props) {
	return (
		<button
			type="button"
			className={cn(css.base, parts.button)}
			data-variant={variant}
			data-small={small}
			disabled={disabled}
			onClick={onClick}
			aria-busy={loading}
		>
			{loading === true && <Spinner label="Loading" />}
			{children}
		</button>
	);
}
