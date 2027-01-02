import { MarkGithubIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { ComponentProps } from "react";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import s from "@/integrations/github/foundations/Mark.module.css";

export function Mark({ className, "aria-hidden": hidden = true, ...props }: ComponentProps<Glyph>) {
	return (
		<MarkGithubIcon
			aria-hidden={hidden}
			aria-label={hidden ? undefined : "GitHub"}
			className={cn(s.mark, className)}
			{...props}
		/>
	);
}
