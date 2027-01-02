import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { workState, type GitHubWorkData } from "@/integrations/github/items/pull-request/Work";
import s from "@/integrations/github/foundations/Primer.module.css";
import w from "@/integrations/github/items/pull-request/Work.module.css";

export interface NotificationData {
	work: GitHubWorkData;
	reason: string;
	when: string;
	unread: boolean;
}

/** The trigger for a notification can differ from the current state of the work. */
export function Notification({
	item,
	register = "native",
}: {
	item: NotificationData;
	register?: Register;
}) {
	const { work, reason, when, unread } = item;
	const state = workState(work);
	return (
		<div
			className={cn(s.base, s.row, w.notification, register === "compact" && s.compact)}
			data-unread={unread || undefined}
		>
			<state.icon className={cn(w.leading, state.ink)} aria-label={state.noun ?? state.label} />
			<div className={s.grow}>
				<small className={s.muted}>
					<bdi dir="ltr">
						{work.repository}#{work.number}
					</bdi>{" "}
					· {state.label}
				</small>
				<div>
					{unread && <span className="sr-only">Unread </span>}
					<bdi>{work.title}</bdi>
				</div>
				<small className={s.muted}>{reason}</small>
			</div>
			<small className={s.muted}>{when}</small>
		</div>
	);
}
