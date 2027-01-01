import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { metrics } from "@/integrations/github/foundations/metrics";
import type { GitHubSignal } from "./states";
import s from "@/integrations/github/foundations/Primer.module.css";

export function State({
	state,
	register = "native",
	size = "medium",
}: {
	state: GitHubSignal;
	register?: Register;
	size?: "small" | "medium";
}) {
	const Icon = state.icon;
	const nativeSize = size === "small" ? metrics.small : metrics.icon;
	return (
		<span
			className={cn(s.base, s.status, state.ink)}
			data-small={size === "small" || undefined}
			data-shape={register === "compact" ? "compact" : state.shape}
		>
			<Icon aria-hidden size={register === "compact" ? metrics.compact : nativeSize} />
			{state.noun && <span className="sr-only">{state.noun} </span>}
			<span>{state.label}</span>
		</span>
	);
}
